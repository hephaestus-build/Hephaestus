package de.tum.cit.aet.hephaestus.work.provider.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmFileVersions;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubActivity {
    private static final int LIMIT = 32;
    private final ScmItemService pins;
    private final ScmItemAccess items;
    private final ScmItemSourceAccess access;
    private final RepositoryReadAccess readers;
    private final ActiveConnections connections;
    private final RepositoryRepository repositories;
    private final IssueRepository issues;
    private final PullRequestRepository pulls;
    private final PullRequestReviewRepository reviews;
    private final PullRequestReviewCommentRepository comments;
    private final ItemIndexService index;
    private final IdentityProviderLookup providers;
    private final ScmCaptureConsent consent;
    private final DeliveredPullRequestCommentLookup deliveries;
    private final ClasspathSourceCatalogRegistry catalog;

    public record Origin(
            long workspaceId,
            long connectionId,
            long repositoryId,
            String repository,
            @Nullable String defaultBranch) {}

    public record Snapshot(
            Origin origin,
            ItemVersion version,
            Detail detail,
            RepositoryReadAccess.Grant grant,
            String connectionEpoch,
            Set<PersonIdentity> contributors,
            Set<Long> relatedItems,
            boolean changeAvailable) {}

    public sealed interface Detail permits Tree, Ticket, Pull, Decision {}

    public record Tree(
            String commit, @Nullable String path, @Nullable String blob) implements Detail {}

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
            List<Decision> decisions,
            List<Inline> discussion,
            List<Closing> closing)
            implements Detail {}

    public record Closing(long itemId, int number, String revision) {}

    public record Decision(
            long nativeId,
            String author,
            long authorId,
            Instant submittedAt,
            String commitId,
            PullRequestReview.State state,
            boolean dismissed,
            @Nullable String body)
            implements Detail {}

    public record Position(
            String path,
            String commit,
            @Nullable Integer startLine,
            @Nullable Integer line,
            PullRequestReviewComment.@Nullable Side startSide,
            PullRequestReviewComment.@Nullable Side side) {}

    public record Inline(
            long nativeId,
            String author,
            Instant createdAt,
            @Nullable Instant updatedAt,
            String body,
            @Nullable String thread,
            PullRequestReviewThread.@Nullable State resolution,
            @Nullable Boolean outdated,
            @Nullable Position position,
            @Nullable Long replyToFeedback) {}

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
        Long connection = item.connectionId();
        if (reader <= 0
                || connection == null
                || !IntegrationKind.GITHUB.name().equals(item.sourceTool())
                || !ScmItemEvents.ALL.contains(item.kind())
                || !access.permits(item, purpose)) return Optional.empty();
        var active = connections
                .findActive(item.workspaceId(), connection)
                .filter(row -> row.kind().equals(IntegrationKind.GITHUB))
                .orElse(null);
        if (active == null || active.connectionId() != connection) return Optional.empty();
        var work = item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                ? items.parent(item, ScmItemEvents.PULL_REQUEST)
                : item;
        var root = work.kind().equals(ScmItemEvents.REPOSITORY) ? work : items.parent(work, ScmItemEvents.REPOSITORY);
        Long repositoryId = root.sourceId();
        if (repositoryId == null || !connection.equals(root.connectionId()) || !connection.equals(work.connectionId()))
            return Optional.empty();
        var grant = readers.proof(item.workspaceId(), connection, repositoryId, reader)
                .orElse(null);
        if (grant == null) return Optional.empty();
        var pin = pins.pin(item, version);
        var source = pin.integration();
        if (source == null
                || source.connectionId() != connection
                || source.workspaceId() != item.workspaceId()
                || !IntegrationKind.GITHUB.equals(source.kind())) return Optional.empty();
        var repo = repositories.findById(repositoryId).orElse(null);
        if (repo == null) return Optional.empty();
        var origin = new Origin(
                item.workspaceId(), connection, repo.getNativeId(), repo.getNameWithOwner(), repo.getDefaultBranch());
        Set<PersonIdentity> writers = new LinkedHashSet<>();
        pin.roles().forEach(role -> writers.add(role.identity()));
        Set<Long> related = new LinkedHashSet<>();
        boolean changeAvailable = false;
        Detail detail;
        var id = item.sourceId();
        if (item.kind().equals(ScmItemEvents.FILE) || item.kind().equals(ScmItemEvents.REPOSITORY)) {
            if (!catalog.isSourceUsePermitted(RepositoryTreeContentSource.KIND, purpose)) return Optional.empty();
            var blob = ScmFileVersions.parse(pin.version());
            detail = new Tree(
                    Objects.requireNonNullElse(
                            pin.version().baseVersion(), pin.version().value()),
                    item.path(),
                    blob.map(ScmFileVersions.Parsed::blobId).orElse(null));
        } else if (id == null) return Optional.empty();
        else if (item.kind().equals(ScmItemEvents.ISSUE)) {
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
                var decision = decision(review, provider, writers);
                if (decision == null) return Optional.empty();
                detail = decision;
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
                    var authors = pins.changeAuthors(pin);
                    changeAvailable = authors.isPresent();
                    authors.ifPresent(writers::addAll);
                }
                detail = pull(item, pull, provider, purpose, writers, related);
            }
        }
        var token = active.fencingToken();
        String epoch = ScmVersion.ofContentDigest(
                        Long.toString(token.lifecycleGeneration()),
                        Long.toString(token.credentialGeneration()),
                        Long.toString(active.version()),
                        Long.toString(item.itemId()),
                        Boolean.toString(changeAvailable),
                        pin.version().value())
                .value();
        return Optional.of(new Snapshot(
                origin,
                pin.version(),
                detail,
                grant,
                epoch,
                Set.copyOf(writers),
                Set.copyOf(related),
                changeAvailable));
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
                        .limit(LIMIT)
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
        var posted = deliveries.findForPullRequest(item.workspaceId(), pull.getId(), ScmItemEvents.PULL_REQUEST);
        List<Decision> decisions = new ArrayList<>();
        if (catalog.isSourceUsePermitted(ReviewThreadContentSource.KIND, purpose)) {
            var recent = reviews.findRecentByPullRequestIdWithAuthor(
                    pull.getId(), false, Set.of(PullRequestReview.State.PENDING), Pageable.ofSize(LIMIT));
            var admitted = admitted(
                    item,
                    ScmItemEvents.PULL_REQUEST_REVIEW,
                    item.itemId(),
                    recent.stream().map(PullRequestReview::getId).toList(),
                    purpose);
            for (var review : recent) {
                var target = admitted.get(review.getId());
                if (target == null || posted.reviews().contains(review.getNativeId())) continue;
                Decision value = decision(review, provider, writers);
                if (value != null) {
                    decisions.add(value);
                    related.add(target.itemId());
                }
            }
        }
        List<Inline> discussion = new ArrayList<>();
        if (catalog.isSourceUsePermitted(PullRequestContentSource.COMMENTS, purpose)) {
            for (var comment : comments.findRecentWithContextByPullRequestId(pull.getId(), Pageable.ofSize(LIMIT))) {
                var at = comment.getCreatedAt();
                var body = comment.getBody();
                var author = comment.getAuthor();
                if (at == null
                        || body == null
                        || comment.isAuthoredTextErased()
                        || ReviewCommand.matches(body)
                        || posted.inline().contains(comment.getNativeId())
                        || !admit(author, provider, writers)) continue;
                var thread = comment.getThread();
                if (thread != null && !Objects.equals(pull, thread.getPullRequest())) continue;
                var parent = comment.getInReplyTo();
                Long reply = parent != null
                                && Objects.equals(pull, parent.getPullRequest())
                                && parent.getProviderId().equals(pull.getProviderId())
                                && posted.inlineFeedback().contains(parent.getNativeId())
                        ? parent.getNativeId()
                        : null;
                discussion.add(new Inline(
                        comment.getNativeId(),
                        author.getLogin(),
                        at,
                        comment.getUpdatedAt(),
                        body,
                        thread == null ? null : thread.getNodeId(),
                        thread == null ? null : thread.getState(),
                        comment.getOutdated(),
                        position(comment),
                        reply));
            }
        }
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
            var admitted = admitted(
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
                List.copyOf(decisions),
                List.copyOf(discussion),
                List.copyOf(closing));
    }

    private Map<Long, ItemRef> admitted(
            ItemRef owner, ItemKind kind, long parent, List<Long> sources, SourceUsePurpose purpose) {
        if (sources.isEmpty()) return Map.of();
        var requested = sources.stream()
                .map(id -> new ItemIndexService.Source(kind.value(), id, Objects.requireNonNull(owner.connectionId())))
                .toList();
        var ids = index.idsOfSources(owner.workspaceId(), requested);
        var refs = index.findAllIndexed(owner.workspaceId(), ids.keySet()).values().stream()
                .filter(row -> !row.removed())
                .map(ItemIndexService.IndexedItem::ref)
                .filter(ref -> Objects.equals(ref.parentId(), parent)
                        && Objects.equals(ref.connectionId(), owner.connectionId())
                        && IntegrationKind.GITHUB.name().equals(ref.sourceTool())
                        && kind.equals(ref.kind()))
                .toList();
        Map<Long, ItemRef> allowed = new HashMap<>();
        var checks = access.prepareChecks(refs, purpose, SourceReadAudience.PROCESSING);
        for (var ref : refs) {
            var check = checks.get(ref);
            if (check != null && check.getAsBoolean()) allowed.put(Objects.requireNonNull(ref.sourceId()), ref);
        }
        return allowed;
    }

    private @Nullable Decision decision(
            PullRequestReview review, IdentityProviderLookup.Provider provider, Set<PersonIdentity> writers) {
        var submitted = review.getSubmittedAt();
        var commit = review.getCommitId();
        var author = review.getAuthor();
        if (submitted == null
                || commit == null
                || commit.isBlank()
                || author == null
                || review.isAuthoredTextErased()
                || review.getState() == PullRequestReview.State.PENDING
                || ReviewCommand.matches(review.getBody())
                || !admit(author, provider, writers)) return null;
        return new Decision(
                review.getNativeId(),
                author.getLogin(),
                author.getNativeId(),
                submitted,
                commit,
                review.getState(),
                review.isDismissed() || review.getState() == PullRequestReview.State.DISMISSED,
                review.getBody());
    }

    private boolean admit(
            @Nullable User author, IdentityProviderLookup.Provider provider, Set<PersonIdentity> writers) {
        if (author == null || !consent.mayRead(author, provider)) return false;
        writers.add(new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null));
        return true;
    }

    static @Nullable Position position(PullRequestReviewComment comment) {
        String revision = comment.reviewedRevision(IntegrationKind.GITHUB);
        if (revision == null) return null;
        boolean original = revision.equals(comment.getOriginalCommitId());
        int line = original ? comment.getOriginalLine() : comment.getLine();
        Integer start = original ? comment.getOriginalStartLine() : comment.getStartLine();
        if (line <= 0 || (start != null && (start <= 0 || start > line))) return null;
        return new Position(
                comment.getPath(),
                revision,
                start,
                line,
                start == null ? null : comment.getStartSide(),
                comment.getSide());
    }
}
