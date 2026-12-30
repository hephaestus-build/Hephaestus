package de.tum.cit.aet.hephaestus.work.provider.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.provider.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
    private static final int LIMIT = 32;
    private final GitHubCaptureAccess captures;
    private final ScmItemService pins;
    private final ScmItemSourceAccess access;
    private final IssueRepository issues;
    private final PullRequestRepository pulls;
    private final PullRequestReviewRepository reviews;
    private final ChangeDiscussion discussions;
    private final IdentityProviderLookup providers;
    private final ScmCaptureConsent consent;
    private final ClasspathSourceCatalogRegistry catalog;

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

    public sealed interface Detail permits Ticket, Pull, Submitted {}

    public record Ticket(
            long nativeId,
            int number,
            String title,
            @Nullable String body,
            Issue.State state,
            @Nullable Instant openedAt,
            @Nullable Instant closedAt,
            @Nullable Instant stateObservedAt,
            List<String> labels,
            @Nullable String milestone)
            implements Detail {}

    public record Pull(
            Ticket ticket,
            String base,
            String head,
            @Nullable String baseBranch,
            @Nullable String headBranch,
            boolean draft,
            @Nullable Instant mergedAt,
            @Nullable String mergeCommit,
            @Nullable ReviewDecision reviewDecision,
            @Nullable HeadCheckRuns checks,
            ChangeDiscussion.Said said,
            List<Closing> closing)
            implements Detail {}

    /** One submitted review as a piece of work of its own. */
    public record Submitted(ChangeDiscussion.Decision decision) implements Detail {}

    public record Closing(long itemId, int number, String revision) {}

    /** A current observation. Retained occasions must be read from their own capture. */
    @Transactional(readOnly = true)
    public Optional<Snapshot> read(ItemRef item, ItemVersion version, long reader, SourceUsePurpose purpose) {
        try {
            return current(item, version, reader, purpose);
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
        var id = item.sourceId();
        if (item.kind().equals(ScmItemEvents.ISSUE)) {
            var issue = issues.findByIdWithRepository(id).orElse(null);
            if (issue == null
                    || !catalog.isSourceUsePermitted(IssueContentSource.CORE, purpose)
                    || issue.isAuthoredTextErased()
                    || !Objects.equals(repo, issue.getRepository())) return Optional.empty();
            detail = ticket(issue);
        } else {
            var provider = providers.findById(repo.getProviderId()).orElse(null);
            if (provider == null) return Optional.empty();
            if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
                if (!catalog.isSourceUsePermitted(ReviewThreadContentSource.KIND, purpose)) return Optional.empty();
                var review = reviews.findById(id).orElse(null);
                if (review == null) return Optional.empty();
                var decision = discussions.decision(review, provider, IntegrationKind.GITHUB);
                if (decision == null) return Optional.empty();
                writers.add(decision.writer());
                detail = new Submitted(decision);
            } else {
                var pull = pulls.findById(id).orElse(null);
                if (pull == null
                        || pull.isAuthoredTextErased()
                        || !Objects.equals(repo, pull.getRepository())
                        || !catalog.isSourceUsePermitted(PullRequestContentSource.CORE, purpose)
                        || !access.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                                .isEmpty()) return Optional.empty();
                if (purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW
                        && catalog.isSourceUsePermitted(PullRequestContentSource.DIFF, purpose)) {
                    changeAuthors = pins.changeAuthors(pin).map(List::copyOf).orElse(null);
                    if (changeAuthors != null) writers.addAll(changeAuthors);
                }
                detail = pull(item, pull, provider, purpose, writers, related);
                if (purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW
                        && catalog.isSourceUsePermitted(LinkedWorkItemContentSource.KIND, purpose)
                        && pull.getClosingIssues().isEmpty()) {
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
                        Long.toString(active.version()),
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

    boolean readsRepository() {
        return catalog.isSourceUsePermitted(
                RepositoryTreeContentSource.KIND, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
    }

    private static Ticket ticket(Issue issue) {
        var milestone = issue.getMilestone();
        return new Ticket(
                issue.getNativeId(),
                issue.getNumber(),
                issue.getTitle(),
                issue.getBody(),
                issue.getState(),
                issue.getCreatedAt(),
                issue.getClosedAt(),
                issue.getNativeStateObservedAt(),
                issue.getLabels().stream()
                        .map(label -> label.getName())
                        .sorted()
                        .toList(),
                milestone == null ? null : milestone.getTitle());
    }

    private Pull pull(
            ItemRef item,
            PullRequest pull,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            Set<PersonIdentity> writers,
            Set<Long> related) {
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        var said = discussions.read(item, pull, provider, IntegrationKind.GITHUB, purpose);
        writers.addAll(said.writers());
        related.addAll(said.related());
        List<Closing> closing = new ArrayList<>();
        if (catalog.isSourceUsePermitted(LinkedWorkItemContentSource.KIND, purpose)) {
            var targets = pull.getClosingIssues().stream()
                    .filter(issue -> Objects.equals(pull.requireRepository(), issue.getRepository())
                            && issue.getDeletedAt() == null
                            && !issue.isAuthoredTextErased())
                    .sorted(Comparator.comparingInt(Issue::getNumber))
                    .limit(LIMIT)
                    .toList();
            long repositoryItem = Objects.requireNonNull(item.parentId());
            var admitted = discussions.admitted(
                    item,
                    ScmItemEvents.ISSUE,
                    repositoryItem,
                    targets.stream().map(Issue::getId).toList(),
                    purpose);
            for (var issue : targets) {
                var target = admitted.get(issue.getId());
                if (target == null) continue;
                var linked = pins.currentVersion(target).orElse(null);
                if (linked != null) {
                    var author = issue.getAuthor();
                    if (author != null && !admit(author, provider, writers)) continue;
                    related.add(repositoryItem);
                    related.add(target.itemId());
                    closing.add(new Closing(target.itemId(), issue.getNumber(), linked.value()));
                }
            }
        }
        var checks = pull.getHeadCheckRuns();
        return new Pull(
                ticket(pull),
                Objects.requireNonNull(pull.getBaseRefOid()),
                head,
                pull.getBaseRefName(),
                pull.getHeadRefName(),
                pull.isDraft(),
                pull.getMergedAt(),
                pull.isMerged() ? pull.getMergeCommitSha() : null,
                pull.getReviewDecision(),
                checks != null
                                && head.equals(checks.sha())
                                && catalog.isSourceUsePermitted(PullRequestContentSource.CHECKS, purpose)
                        ? checks
                        : null,
                said,
                List.copyOf(closing));
    }

    private boolean admit(
            @Nullable User author, IdentityProviderLookup.Provider provider, Set<PersonIdentity> writers) {
        if (author == null || !consent.mayRead(author, provider)) return false;
        writers.add(new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null));
        return true;
    }
}
