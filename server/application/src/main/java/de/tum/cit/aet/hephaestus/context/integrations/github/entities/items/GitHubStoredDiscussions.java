package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredThread;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredDiscussions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

/** What people wrote on GitHub's issues and pull requests, as the evidence of a review reads it. */
@Component
@RequiredArgsConstructor
class GitHubStoredDiscussions implements ToolStoredDiscussions {
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final PullRequestReviewCommentRepository lineComments;
    private final PullRequestReviewThreadRepository threads;
    private final IssueCommentRepository messages;

    @Override
    public Optional<StoredDiscussion> state(long workId) {
        return issues.findById(workId)
                .map(this::state)
                .or(() -> pullRequests.findById(workId).map(GitHubStoredDiscussions::state));
    }

    /** Only the count tells of missing comments: a larger one proves some, and a smaller one proves nothing. */
    private StoredDiscussion state(Issue issue) {
        Integer expected = issue.getCommentsCount();
        if (expected == null) return new StoredDiscussion(ScmCapturedWork.COMMENT_COUNT_UNKNOWN, true);
        return expected > messages.countByIssue_Id(Objects.requireNonNull(issue.getId()))
                ? new StoredDiscussion(ScmCapturedWork.COMMENTS_NOT_READ_WHOLE, true)
                : StoredDiscussion.WHOLE;
    }

    private static StoredDiscussion state(PullRequest pull) {
        return Boolean.TRUE.equals(pull.getDiscussionReadWhole())
                ? StoredDiscussion.WHOLE
                : new StoredDiscussion(ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE, true);
    }

    @Override
    public List<StoredMessage> messages(long workId) {
        return messages.findMessages(workId);
    }

    @Override
    public List<StoredLineComment> lineComments(long changeId, int limit) {
        return lineComments.findSubmittedByPullRequestId(changeId, Limit.of(limit)).stream()
                .map(GitHubStoredDiscussions::stored)
                .toList();
    }

    static StoredLineComment stored(PullRequestReviewComment comment) {
        var thread = comment.getThread();
        var parent = comment.getInReplyTo();
        return new StoredLineComment(
                Objects.requireNonNull(comment.getId()),
                comment.getNativeId(),
                thread == null
                        ? null
                        : new StoredLineComment.InThread(
                                Objects.requireNonNull(thread.getId()),
                                thread.getNodeId(),
                                resolved(thread),
                                thread.getResolvedAt()),
                parent == null
                        ? null
                        : new StoredLineComment.Parent(
                                Objects.requireNonNull(parent.getId()),
                                parent.getNativeId(),
                                parent.getAuthor(),
                                parent.getBody()),
                comment.getPath(),
                comment.getLine() > 0 ? comment.getLine() : null,
                side(comment.getSide()),
                comment.getOutdated(),
                comment.reviewedRevision(),
                position(comment),
                comment.getAuthor(),
                comment.getBody(),
                comment.isAuthoredTextErased(),
                comment.getCreatedAt(),
                comment.getUpdatedAt());
    }

    /** GitHub moves the current lines with each push. The original ones stay at the revision that was reviewed. */
    private static StoredLineComment.@Nullable Position position(PullRequestReviewComment comment) {
        var commit = comment.reviewedRevision();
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
        return threads.findAllWithComments(changeId).stream()
                .map(thread -> stored(thread, changeId))
                .toList();
    }

    private static StoredThread stored(PullRequestReviewThread thread, long changeId) {
        var resolver = thread.getResolvedBy();
        return new StoredThread(
                Objects.requireNonNull(thread.getId()),
                thread.getPath(),
                thread.getLine(),
                resolved(thread),
                resolver == null ? null : resolver.getLogin(),
                thread.getResolvedAt(),
                thread.getOutdated(),
                thread.getCreatedAt(),
                thread.getComments().stream()
                        .filter(comment -> submitted(comment, changeId))
                        .map(comment -> new StoredThread.Comment(comment.getNativeId(), comment.getBody()))
                        .toList());
    }

    private static boolean resolved(PullRequestReviewThread thread) {
        return thread.getState() == PullRequestReviewThread.State.RESOLVED;
    }

    /** Only its author can read a comment of a review that is not submitted. */
    private static boolean submitted(PullRequestReviewComment comment, long changeId) {
        var review = comment.getReview();
        if (review == null) return false;
        var pull = review.getPullRequest();
        return pull != null
                && Objects.equals(review.getServerId(), comment.getServerId())
                && Objects.equals(pull.getId(), changeId)
                && review.getState() != PullRequestReview.State.PENDING
                && review.getState() != PullRequestReview.State.UNKNOWN;
    }

    @Override
    public List<StoredReview> reviewsOf(long changeId) {
        return reviews.findSubmittedByPullRequestId(changeId).stream()
                .map(GitHubStoredWork::stored)
                .toList();
    }

    @Override
    public Set<Entry> present(long workspaceId, long workId, Set<Entry> requested) {
        return messages
                .findPresent(
                        workspaceId,
                        workId,
                        ids(requested, Kind.ISSUE_COMMENT),
                        ids(requested, Kind.INLINE_COMMENT),
                        ids(requested, Kind.REVIEW_DECISION),
                        ids(requested, Kind.LINKED_ISSUE))
                .stream()
                .map(row -> new Entry(Kind.valueOf(row.kind()), row.id()))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Long[] ids(Set<Entry> entries, Kind kind) {
        return entries.stream()
                .filter(entry -> entry.kind() == kind)
                .map(Entry::id)
                .toArray(Long[]::new);
    }
}
