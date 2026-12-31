package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Position;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.ReviewState;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Side;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.StoredLineComment;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.StoredReview;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.ThreadState;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Words;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.Named;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.NamedIssue;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** The stored rows of a merge request, as the readers of changes take them. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabStoredChange {
    private final IssueRepository issues;
    private final PullRequestReviewRepository reviews;
    private final PullRequestReviewCommentRepository lineComments;
    private final IssueCommentRepository comments;

    ChangeDiscussion.Stored discussion(PullRequest pull) {
        return new Discussion(pull);
    }

    LinkedIssues.Stored work(PullRequest pull) {
        return new Work(pull);
    }

    static StoredReview review(PullRequestReview review) {
        return new StoredReview(
                review.getId(),
                new Words(
                        review.getNativeId(),
                        review.getAuthor(),
                        review.getSubmittedAt(),
                        null,
                        review.getBody(),
                        review.isAuthoredTextErased()),
                review.getCommitId(),
                ReviewState.valueOf(review.getState().name()),
                review.isDismissed());
    }

    static StoredLineComment lineComment(PullRequestReviewComment comment) {
        var thread = comment.getThread();
        var parent = comment.getInReplyTo();
        return new StoredLineComment(
                new Words(
                        comment.getNativeId(),
                        comment.getAuthor(),
                        comment.getCreatedAt(),
                        comment.getUpdatedAt(),
                        comment.getBody(),
                        comment.isAuthoredTextErased()),
                thread == null ? null : thread.getNodeId(),
                thread == null ? null : ThreadState.valueOf(thread.getState().name()),
                comment.getOutdated(),
                position(comment),
                parent != null
                                && Objects.equals(comment.getPullRequest(), parent.getPullRequest())
                                && parent.getProviderId().equals(comment.getProviderId())
                        ? parent.getNativeId()
                        : null);
    }

    private static @Nullable Position position(PullRequestReviewComment comment) {
        return Position.of(
                comment.getPath(),
                comment.getCommitId(),
                comment.getStartLine(),
                comment.getLine(),
                side(comment.getStartSide()),
                side(comment.getSide()));
    }

    private static @Nullable Side side(PullRequestReviewComment.@Nullable Side side) {
        return side == null ? null : Side.valueOf(side.name());
    }

    private static NamedIssue issue(Issue issue) {
        return new NamedIssue(
                issue.getId(),
                issue.getNumber(),
                issue.getAuthor(),
                issue.isAuthoredTextErased(),
                issue.getTitle(),
                issue.getBody(),
                issue.isOpen() ? State.OPEN : State.CLOSED,
                issue.getCreatedAt(),
                issue.getClosedAt(),
                issue.getHtmlUrl(),
                issue.getLabels().stream().map(Label::getName).sorted().toList());
    }

    @RequiredArgsConstructor
    private final class Discussion implements ChangeDiscussion.Stored {
        private final PullRequest pull;

        @Override
        public long changeId() {
            return pull.getId();
        }

        @Override
        public @Nullable String limitation() {
            return ScmDiscussionSource.limitation(
                    IntegrationKind.GITLAB, pull.getDiscussionReadWhole(), pull.getDiscussionUnstoredNotes());
        }

        @Override
        public List<StoredReview> reviews() {
            // The row of an erased reviewer is used again, so nobody can say whose decision it was.
            return reviews
                    .findRecentByPullRequestIdWithAuthor(
                            pull.getId(), true, Set.of(PullRequestReview.State.PENDING), Pageable.unpaged())
                    .reversed()
                    .stream()
                    .filter(review -> review.getAuthor() != null)
                    .map(GitLabStoredChange::review)
                    .toList();
        }

        @Override
        public List<StoredLineComment> lineComments() {
            return lineComments
                    .findRecentWithContextByPullRequestId(
                            pull.getId(), IntegrationKind.GITLAB.name(), Pageable.unpaged())
                    .reversed()
                    .stream()
                    .filter(comment -> comment.getThread() == null
                            || pull.equals(comment.getThread().getPullRequest()))
                    .map(GitLabStoredChange::lineComment)
                    .toList();
        }

        @Override
        public List<Words> comments() {
            return comments.findRecentByIssueIdWithAuthor(pull.getId(), Pageable.unpaged()).reversed().stream()
                    .map(comment -> new Words(
                            comment.getNativeId(),
                            comment.getAuthor(),
                            comment.getCreatedAt(),
                            comment.getUpdatedAt(),
                            comment.getBody(),
                            comment.isAuthoredTextErased()))
                    .toList();
        }
    }

    @RequiredArgsConstructor
    private final class Work implements LinkedIssues.Stored {
        private final PullRequest pull;

        @Override
        public List<NamedIssue> closing() {
            return pull.getClosingIssues().stream()
                    .filter(issue -> issue.getDeletedAt() == null
                            && Objects.equals(pull.requireRepository(), issue.getRepository()))
                    .map(GitLabStoredChange::issue)
                    .toList();
        }

        @Override
        public List<Named> numbered(Collection<Integer> numbers) {
            long repository = pull.requireRepository().getId();
            return issues.findAllByRepositoryIdAndNumberIn(repository, numbers, false).stream()
                    .<Named>map(GitLabStoredChange::issue)
                    .toList();
        }
    }
}
