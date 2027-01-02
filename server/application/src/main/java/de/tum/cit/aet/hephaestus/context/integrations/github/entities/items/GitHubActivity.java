package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.IssueDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Standing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubActivity {
    private final GitHubCaptureAccess captures;
    private final ScmItemService pins;
    private final ScmItemSourceAccess access;
    private final IssueRepository issues;
    private final PullRequestRepository pulls;
    private final StoredWorkReader stored;
    private final ChangeDiscussion discussions;
    private final IssueDetails issueDetails;
    private final IdentityProviderLookup providers;
    private final LinkedIssues linked;
    private final ItemDescriptorRegistry descriptors;

    public record Origin(
            long workspaceId,
            long connectionId,
            long repositoryId,
            String repository,
            @Nullable String defaultBranch) {}

    /**
     * @param contributors everyone in this snapshot, also a person with a role and no words
     * @param authors who wrote the title and the description
     * @param changeAuthors the people of the commits, or null when this purpose may not read the change
     */
    public record Snapshot(
            Origin origin,
            ItemVersion version,
            Detail detail,
            RepositoryReadAccess.Grant grant,
            String connectionEpoch,
            Set<PersonIdentity> contributors,
            List<PersonIdentity> authors,
            Set<Long> relatedItems,
            @Nullable List<PersonIdentity> changeAuthors,
            @Nullable ClosingCheck closingCheck) {}

    public record ClosingCheck(ConnectionFencingToken token, String url, Instant updatedAt) {}

    public sealed interface Detail permits Tracked, Pull, Submitted {}

    public record Ticket(
            @Nullable Long nativeId,
            int number,
            String title,
            @Nullable String body,
            GitHubWork.State state,
            @Nullable Instant openedAt,
            @Nullable Instant closedAt,
            List<String> labels,
            @Nullable String milestone) {}

    /** An issue. */
    public record Tracked(Ticket ticket, IssueDetails.Read details) implements Detail {}

    /** @param mergedByAuthor null if the change did not merge, or if one of the two people is not known */
    public record Pull(
            Ticket ticket,
            String base,
            String head,
            @Nullable String baseBranch,
            @Nullable String headBranch,
            boolean draft,
            @Nullable Instant mergedAt,
            @Nullable Boolean mergedByAuthor,
            @Nullable String mergeCommit,
            @Nullable ReviewDecision reviewDecision,
            @Nullable HeadCheckRuns checks,
            ChangeDiscussion.Said said,
            LinkedIssues.@Nullable Linked issues)
            implements Detail {}

    /** One submitted review as a piece of work of its own. */
    public record Submitted(ChangeDiscussion.Decision decision) implements Detail {}

    /** A current observation. Retained occasions must be read from their own capture. */
    @Transactional(readOnly = true)
    public Optional<Snapshot> read(ItemRef item, ItemVersion version, long reader, SourceUsePurpose purpose) {
        try {
            return current(item, version, reader, purpose);
        } catch (ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    /** What the access of this reader rests on, whatever the version of the work is now. */
    @Transactional(readOnly = true)
    public Optional<Standing> standing(ItemRef item, long reader, SourceUsePurpose purpose) {
        try {
            return captures.admit(item, null, reader, purpose).map(capture -> {
                var token = capture.connection().fencingToken();
                return new Standing(
                        capture.grant().expiresAt(),
                        ScmVersion.ofContentDigest(
                                        "github.standing",
                                        Long.toString(token.connectionId()),
                                        Long.toString(token.lifecycleGeneration()),
                                        String.valueOf(capture.repository().getId()))
                                .value());
            });
        } catch (ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<Snapshot> current(ItemRef item, ItemVersion version, long reader, SourceUsePurpose purpose) {
        var capture = captures.admit(item, version, reader, purpose).orElse(null);
        if (capture == null) return Optional.empty();
        var active = capture.connection();
        var pin = capture.pin();
        var repo = capture.repository();
        var origin = new Origin(
                item.workspaceId(),
                active.connectionId(),
                repo.getNativeId(),
                repo.getNameWithOwner(),
                repo.getDefaultBranch());
        Set<PersonIdentity> writers = new LinkedHashSet<>();
        pin.roles().forEach(role -> writers.add(role.identity()));
        Set<Long> related = new LinkedHashSet<>();
        var authors = pin.roles().stream()
                .filter(role -> role.role() == AboutRole.AUTHOR)
                .map(RoleHolder::identity)
                .distinct()
                .toList();
        List<PersonIdentity> changeAuthors = null;
        ClosingCheck closingCheck = null;
        Detail detail;
        var id = captures.storedId(item, active.connectionId()).orElse(null);
        if (id == null) return Optional.empty();
        var provider = providers.findById(repo.getServerId()).orElse(null);
        if (provider == null) return Optional.empty();
        if (item.kind().isIssue()) {
            var issue = issues.findByIdWithRepository(id).orElse(null);
            if (issue == null
                    || !descriptors.isSourceUsePermitted(IssueContentSource.CORE, purpose)
                    || issue.isAuthoredTextErased()
                    || !Objects.equals(repo, issue.getRepository())) return Optional.empty();
            var row = stored.issue(issue.getId()).orElse(null);
            if (row == null) return Optional.empty();
            var details = issueDetails.read(item.workspaceId(), row, provider, purpose);
            if (details.said() != null) writers.addAll(details.said().writers());
            detail = new Tracked(ticket(issue), details);
        } else {
            if (item.kind().value().equals(ItemKind.GITHUB_PULL_REQUEST_REVIEW)) {
                if (!descriptors.isSourceUsePermitted(ReviewThreadContentSource.KIND, purpose)) return Optional.empty();
                var review = stored.review(id).orElse(null);
                if (review == null) return Optional.empty();
                var decision = discussions.decision(review, provider);
                if (decision == null) return Optional.empty();
                writers.add(decision.writer());
                detail = new Submitted(decision);
            } else {
                var pull = pulls.findById(id).orElse(null);
                if (pull == null
                        || pull.isAuthoredTextErased()
                        || !Objects.equals(repo, pull.getRepository())
                        || !descriptors.isSourceUsePermitted(PullRequestContentSource.CORE, purpose)
                        || !access.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                                .isEmpty()) return Optional.empty();
                if (purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW
                        && descriptors.isSourceUsePermitted(PullRequestContentSource.DIFF, purpose)) {
                    changeAuthors = pins.changeAuthors(pin).map(List::copyOf).orElse(null);
                    if (changeAuthors != null) writers.addAll(changeAuthors);
                }
                detail = pull(pin, pull, provider, purpose, changeAuthors != null, writers, related);
                if (purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW
                        && descriptors.isSourceUsePermitted(LinkedWorkItemContentSource.KIND, purpose)
                        && pulls.findClosingIssuesById(item.workspaceId(), item.connectionId(), item.itemId())
                                .isEmpty()) {
                    var url = pull.getHtmlUrl();
                    var updated = pull.getUpdatedAt();
                    if (url != null && !url.isBlank() && updated != null) {
                        closingCheck = new ClosingCheck(active.fencingToken(), url, updated);
                    }
                }
            }
        }
        var token = active.fencingToken();
        String epoch = ScmVersion.ofContentDigest(
                        Long.toString(token.lifecycleGeneration()),
                        Long.toString(token.credentialGeneration()),
                        Long.toString(item.itemId()),
                        Boolean.toString(changeAuthors != null),
                        pin.version().value())
                .value();
        return Optional.of(new Snapshot(
                origin,
                pin.version(),
                detail,
                capture.grant(),
                epoch,
                Set.copyOf(writers),
                authors,
                Set.copyOf(related),
                changeAuthors,
                closingCheck));
    }

    private static Ticket ticket(GitHubWork issue) {
        var milestone = issue.getMilestone();
        return new Ticket(
                issue.getNativeId(),
                issue.getNumber(),
                issue.getTitle(),
                issue.getBody(),
                issue.getState(),
                issue.getCreatedAt(),
                issue.getClosedAt(),
                issue.getLabels().stream()
                        .map(label -> label.getName())
                        .sorted()
                        .toList(),
                milestone == null ? null : milestone.getTitle());
    }

    private Pull pull(
            ItemSnapshot pin,
            PullRequest pull,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            boolean readsCommits,
            Set<PersonIdentity> writers,
            Set<Long> related) {
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        var change = stored.change(pull.getId()).orElseThrow();
        var said = discussions.read(pin.item(), change, provider, purpose);
        writers.addAll(said.writers());
        related.addAll(said.related());
        LinkedIssues.Linked named = null;
        if (descriptors.isSourceUsePermitted(LinkedWorkItemContentSource.KIND, purpose)) {
            named = linked.read(pin, change, provider, purpose, true, readsCommits);
            writers.addAll(named.writers());
            related.addAll(named.related());
        }
        var checks =
                pulls.findHeadCheckRuns(pin.item().workspaceId(), pull.getId()).orElse(null);
        return new Pull(
                ticket(pull),
                Objects.requireNonNull(pull.getBaseRefOid()),
                head,
                pull.getBaseRefName(),
                pull.getHeadRefName(),
                pull.isDraft(),
                pull.getMergedAt(),
                pull.isMerged() ? ChangeDiscussion.same(pull.getMergedBy(), pull.getAuthor()) : null,
                pull.isMerged() ? pull.getMergeCommitSha() : null,
                pull.getReviewDecision(),
                checks != null
                                && head.equals(checks.sha())
                                && descriptors.isSourceUsePermitted(PullRequestContentSource.CHECKS, purpose)
                        ? checks
                        : null,
                said,
                named);
    }
}
