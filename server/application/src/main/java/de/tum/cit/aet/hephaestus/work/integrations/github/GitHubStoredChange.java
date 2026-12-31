package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.Label;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewCommentRepository;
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
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** GitHub's own rows of a pull request, as the readers of changes take them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubStoredChange {
    private final IssueRepository issues;
    private final PullRequestRepository pulls;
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

    /** GitHub moves the current lines with each push. The original ones stay at the revision that was reviewed. */
    private static @Nullable Position position(PullRequestReviewComment comment) {
        var original = comment.getOriginalCommitId();
        boolean reviewed = original != null && !original.isBlank();
        return Position.of(
                comment.getPath(),
                reviewed ? original : comment.getCommitId(),
                reviewed ? comment.getOriginalStartLine() : comment.getStartLine(),
                reviewed ? comment.getOriginalLine() : comment.getLine(),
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
            return ScmDiscussionSource.limitation(IntegrationKind.GITHUB, pull.getDiscussionReadWhole(), null);
        }

        @Override
        public List<StoredReview> reviews() {
            return reviews.findSubmittedByPullRequestId(pull.getId()).stream()
                    .map(GitHubStoredChange::review)
                    .toList();
        }

        @Override
        public List<StoredLineComment> lineComments() {
            return lineComments.findSubmittedByPullRequestId(pull.getId()).stream()
                    .filter(comment -> comment.getThread() == null
                            || pull.equals(comment.getThread().getPullRequest()))
                    .map(GitHubStoredChange::lineComment)
                    .toList();
        }

        @Override
        public List<Words> comments() {
            return comments.findByPullRequestIdWithAuthor(pull.getId()).stream()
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
            return pulls.findClosingIssuesById(pull.getId()).stream()
                    .filter(issue -> issue.getDeletedAt() == null)
                    .map(GitHubStoredChange::issue)
                    .toList();
        }

        @Override
        public List<Named> numbered(Collection<Integer> numbers) {
            long repository = pull.getRepository().getId();
            return Stream.<Named>concat(
                            issues.findAllByRepositoryIdAndNumberIn(repository, numbers).stream()
                                    .map(GitHubStoredChange::issue),
                            pulls.findNamedChanges(repository, numbers).stream())
                    .toList();
        }
    }
}
