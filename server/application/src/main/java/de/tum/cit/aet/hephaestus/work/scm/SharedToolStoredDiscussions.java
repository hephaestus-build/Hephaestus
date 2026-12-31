package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment.Side;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredDiscussions;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** What people wrote on the work of the tools that share their tables. */
@Component
@RequiredArgsConstructor
public class SharedToolStoredDiscussions implements ToolStoredDiscussions {
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final IssueCommentRepository messages;
    private final PullRequestReviewCommentRepository comments;
    private final PullRequestReviewThreadRepository threads;
    private final PullRequestReviewRepository reviews;
    private final ErasedGitLabReviews erased;
    private final SharedDiscussionEntryRepository entries;
    private final IdentityProviderLookup providers;
    private final SharedToolStoredWork work;

    @Override
    public Optional<StoredDiscussion> state(long workId) {
        var pull = pullRequests.findById(workId);
        if (pull.isPresent()) return pull.map(this::state);
        return issues.findByIdWithRepository(workId).map(this::state);
    }

    private StoredDiscussion state(PullRequest pull) {
        var limitation = ScmDiscussionSource.limitation(
                kind(pull), pull.getDiscussionReadWhole(), pull.getDiscussionUnstoredNotes());
        return new StoredDiscussion(
                limitation, neverObserved(pull) || !Boolean.TRUE.equals(pull.getDiscussionReadWhole()));
    }

    private StoredDiscussion state(Issue issue) {
        // Missing counts cannot prove coverage. A larger provider count proves missing comments; a smaller count does
        // not prove that the mirror is current.
        Integer expected = issue.getCommentsCount();
        String gap = null;
        if (expected == null) gap = ScmCapturedWork.COMMENT_COUNT_UNKNOWN;
        else if (expected > messages.countByIssueId(issue.getId())) gap = ScmCapturedWork.COMMENTS_NOT_READ_WHOLE;
        var notes = issue.getDiscussionUnstoredNotes();
        var reason = ScmDiscussionSource.limitation(kind(issue), gap == null, notes);
        var limitation = gap != null && ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE.equals(reason) ? gap : reason;
        // GitLab counts even the notes that we could not store. Sync owns the next read of a known gap.
        boolean known = gitLab(issue) && expected != null && notes != null && notes != UnstoredNotes.NONE;
        return new StoredDiscussion(limitation, neverObserved(issue) || (gap != null && !known));
    }

    private boolean neverObserved(Issue issue) {
        return gitLab(issue) && issue.getDiscussionUnstoredNotes() == null;
    }

    private boolean gitLab(Issue issue) {
        return IntegrationKind.GITLAB.equals(kind(issue));
    }

    private @Nullable IntegrationKind kind(Issue issue) {
        return providers
                .findById(Objects.requireNonNull(issue.getProviderId()))
                .map(provider -> IntegrationKind.of(provider.type()))
                .orElse(null);
    }

    @Override
    public List<StoredMessage> messages(long workId) {
        return messages.findMessages(workId);
    }

    @Override
    public List<StoredLineComment> lineComments(long changeId, int limit) {
        var kind = pullRequests.findById(changeId).map(this::kind).orElse(null);
        if (kind == null) return List.of();
        return comments
                .findRecentWithContextByPullRequestId(
                        changeId, kind.name(), limit == Integer.MAX_VALUE ? Pageable.unpaged() : Pageable.ofSize(limit))
                .stream()
                .map(comment -> stored(comment, kind))
                .toList();
    }

    private static StoredLineComment stored(PullRequestReviewComment comment, IntegrationKind kind) {
        var thread = comment.getThread();
        var parent = comment.getInReplyTo();
        String commit = comment.reviewedRevision(kind);
        return new StoredLineComment(
                Objects.requireNonNull(comment.getId()),
                Objects.requireNonNull(comment.getNativeId()),
                thread == null || thread.getId() == null
                        ? null
                        : new StoredLineComment.InThread(
                                thread.getId(),
                                thread.getNodeId(),
                                thread.getState() == PullRequestReviewThread.State.RESOLVED,
                                thread.getResolvedAt()),
                parent == null || parent.getId() == null
                        ? null
                        : new StoredLineComment.Parent(
                                parent.getId(),
                                Objects.requireNonNull(parent.getNativeId()),
                                parent.getAuthor(),
                                parent.getBody()),
                comment.getPath(),
                comment.getLine() > 0 ? comment.getLine() : null,
                side(comment.getSide()),
                comment.getOutdated(),
                commit,
                position(comment, commit),
                comment.getAuthor(),
                comment.getBody(),
                comment.isAuthoredTextErased(),
                comment.getCreatedAt(),
                comment.getUpdatedAt());
    }

    private static StoredLineComment.@Nullable Position position(
            PullRequestReviewComment comment, @Nullable String commit) {
        if (commit == null) return null;
        boolean original = commit.equals(comment.getOriginalCommitId());
        int line = original ? comment.getOriginalLine() : comment.getLine();
        Integer start = original ? comment.getOriginalStartLine() : comment.getStartLine();
        if (line <= 0 || (start != null && (start <= 0 || start > line))) return null;
        return new StoredLineComment.Position(
                start, line, start == null ? null : side(comment.getStartSide()), side(comment.getSide()));
    }

    private static @Nullable Side side(PullRequestReviewComment.@Nullable Side side) {
        return switch (side) {
            case LEFT -> Side.LEFT;
            case RIGHT -> Side.RIGHT;
            case UNKNOWN -> null;
            case null -> null;
        };
    }

    @Override
    public List<StoredThread> threads(long changeId) {
        var ids = threads.findRecentIdsByPullRequestId(changeId, Pageable.unpaged());
        if (ids.isEmpty()) return List.of();
        boolean reviewed = pullRequests.findById(changeId).filter(this::gitLab).isEmpty();
        return threads.findAllByIdWithResolvedBy(new ArrayList<>(ids)).stream()
                .map(thread -> stored(thread, changeId, reviewed))
                .toList();
    }

    private static StoredThread stored(PullRequestReviewThread thread, long changeId, boolean reviewed) {
        var resolver = thread.getResolvedBy();
        return new StoredThread(
                Objects.requireNonNull(thread.getId()),
                thread.getPath(),
                thread.getLine(),
                thread.getState() == PullRequestReviewThread.State.RESOLVED,
                resolver == null ? null : resolver.getLogin(),
                thread.getResolvedAt(),
                thread.getOutdated(),
                thread.getCreatedAt(),
                thread.getComments().stream()
                        .filter(comment -> !reviewed || submitted(comment, changeId))
                        .map(comment -> new StoredThread.Comment(
                                Objects.requireNonNull(comment.getNativeId()), comment.getBody()))
                        .toList());
    }

    private static boolean submitted(PullRequestReviewComment comment, long changeId) {
        var review = comment.getReview();
        if (review == null || !Objects.equals(review.getProviderId(), comment.getProviderId())) return false;
        var pull = review.getPullRequest();
        return pull != null
                && Objects.equals(pull.getId(), changeId)
                && review.getState() != null
                && review.getState() != PullRequestReview.State.PENDING
                && review.getState() != PullRequestReview.State.UNKNOWN;
    }

    @Override
    public List<StoredReview> reviewsOf(long changeId) {
        boolean gitLab = pullRequests.findById(changeId).filter(this::gitLab).isPresent();
        return erased
                .without(reviews.findRecentByPullRequestIdWithAuthor(
                        changeId, gitLab, Set.of(PullRequestReview.State.PENDING), Pageable.unpaged()))
                .stream()
                .map(work::stored)
                .toList();
    }

    @Override
    public Set<Entry> present(long workspaceId, long workId, Set<Entry> requested) {
        return entries
                .findPresent(workspaceId, workId, new SharedDiscussionEntryRepository.Requested(requested))
                .stream()
                .map(row -> new Entry(Kind.valueOf(row.kind()), row.id()))
                .collect(Collectors.toUnmodifiableSet());
    }
}
