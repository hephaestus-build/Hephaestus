package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.IssueDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabActivity.Merge;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.HeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** What people said on a merge request, what its pipeline found and who wrote its commits. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabChanges {
    /** A manual job waits for a person, not for the pipeline, so its state is a result. */
    private static final Set<String> ENDED = Set.of("SUCCESS", "FAILED", "CANCELED", "SKIPPED", "MANUAL");

    private final MergeRequestRepository mergeRequests;
    private final StoredWorkReader stored;
    private final ChangeDiscussion discussions;
    private final IssueDetails issueDetails;
    private final LinkedIssues linked;
    private final ScmItemService items;
    private final ScmItemSourceAccess permissions;
    private final ItemDescriptorRegistry descriptors;
    private final ObjectMapper mapper;

    /**
     * When the work was opened, closed and merged.
     *
     * @param draft null for an issue, and for a merge request that nobody has read yet
     * @param mergedByAuthor null if the work did not merge, or if one of the two people is not known
     */
    record Life(
            StoredWork.State state,
            @Nullable Boolean draft,
            @Nullable Instant openedAt,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            @Nullable Boolean mergedByAuthor) {}

    /** @param source the row of a merge request or of an issue that the caller has admitted */
    Optional<Life> life(long source) {
        var change = stored.change(source).orElse(null);
        if (change != null) {
            var work = change.work();
            boolean merged = work.state() == StoredWork.State.MERGED;
            return life(
                    work,
                    change.head() == null ? null : change.draft(),
                    merged ? change.mergedAt() : null,
                    merged ? ChangeDiscussion.same(change.mergedBy(), work.author()) : null);
        }
        return stored.issue(source).flatMap(issue -> life(issue.work(), null, null, null));
    }

    private static Optional<Life> life(
            StoredWork work, @Nullable Boolean draft, @Nullable Instant mergedAt, @Nullable Boolean mergedByAuthor) {
        // Work that only other work named has no state yet.
        return Optional.ofNullable(work.state())
                .map(state -> new Life(state, draft, work.createdAt(), work.closedAt(), mergedAt, mergedByAuthor));
    }

    /** @param source the row of an issue that the caller has admitted for this purpose */
    Optional<IssueDetails.Read> issue(
            long workspaceId, long source, IdentityProviderLookup.Provider provider, SourceUsePurpose purpose) {
        return stored.issue(source).map(issue -> issueDetails.read(workspaceId, issue, provider, purpose));
    }

    /**
     * The caller has admitted {@code item} and its connection for this purpose.
     *
     * @param source the row of the merge request that {@code item} names
     * @param issues whether the reader may read the issues of the project
     * @param code whether the reader may read the code
     */
    Optional<Merge> read(
            ItemRef item,
            long source,
            String revision,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            boolean issues,
            boolean code) {
        var pull = mergeRequests.findById(source).orElse(null);
        var change = stored.change(source).orElse(null);
        if (pull == null || change == null) return Optional.empty();
        boolean review = purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        var pinned = pin(item, revision);
        var authors = pinned != null
                        && review
                        && code
                        && descriptors.isSourceUsePermitted(PullRequestContentSource.DIFF, purpose)
                        && permissions
                                .partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                                .isEmpty()
                ? changeAuthors(pinned)
                : null;
        return Optional.of(new Merge(
                discussions.read(item, change, provider, purpose),
                code && descriptors.isSourceUsePermitted(PullRequestContentSource.CHECKS, purpose)
                        ? checks(
                                pull.getHeadSha(),
                                mergeRequests
                                        .findHeadPipeline(item.workspaceId(), source)
                                        .orElse(null),
                                provider.serverUrl())
                        : null,
                authors,
                pinned != null && descriptors.isSourceUsePermitted(LinkedWorkItemContentSource.KIND, purpose)
                        ? linked.read(pinned, change, provider, purpose, issues, authors != null)
                        : null));
    }

    private @Nullable ItemSnapshot pin(ItemRef item, String revision) {
        try {
            return items.pin(item, new ItemVersion(revision, null));
        } catch (ItemCaptureException unavailable) {
            return null;
        }
    }

    private @Nullable List<PersonIdentity> changeAuthors(ItemSnapshot pinned) {
        return items.changeAuthors(pinned)
                .map(authors -> authors.stream()
                        .sorted(Comparator.comparing(PersonIdentity::subject))
                        .toList())
                .orElse(null);
    }

    /** GitLab can still show the pipeline of an earlier commit as the head pipeline. That one says nothing here. */
    static @Nullable HeadCheckRuns checks(@Nullable String head, @Nullable HeadPipeline stored, String origin) {
        if (head == null || stored == null || !head.equals(stored.sha())) return null;
        var observed = stored.observedAt();
        if (observed == null) return null;
        var pipeline = stored.details();
        if (pipeline == null)
            return stored.status() == null ? new HeadCheckRuns(head, List.of(), true, observed, null) : null;
        var runs = pipeline.jobs().stream()
                .map(job -> new HeadCheckRuns.Run(
                        job.name(),
                        job.stage(),
                        job.status().toLowerCase(Locale.ROOT),
                        ENDED.contains(job.status()),
                        origin + job.path(),
                        job.startedAt(),
                        job.finishedAt()))
                .toList();
        return new HeadCheckRuns(
                head, runs, pipeline.complete() && runs.stream().allMatch(HeadCheckRuns.Run::finished), observed, null);
    }

    /** The same for the same content on each server. */
    String digest(Object read) {
        return ScmVersion.contentHash(mapper.writeValueAsBytes(read));
    }
}
