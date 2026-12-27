package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One provider event for each {@link ActivityEventType}. Each kind of moment has its own hour, so an act that takes the
 * wrong one shows.
 *
 * @param author wrote the pull request, the issue and the commit
 * @param reviewer wrote the review and the comments, and resolved the thread
 */
public record EveryActivityEvent(
        long workspace,
        RepositoryRef repository,
        long author,
        long reviewer,
        long pullRequest,
        long issue,
        long review,
        long comment,
        long reviewComment,
        long reviewThread,
        long commit) {

    public static final Instant CREATED = Instant.parse("2026-01-10T01:00:00.123456Z");
    public static final Instant UPDATED = Instant.parse("2026-01-10T02:00:00Z");
    public static final Instant CLOSED = Instant.parse("2026-01-10T03:00:00Z");
    public static final Instant MERGED = Instant.parse("2026-01-10T04:00:00Z");
    public static final Instant SUBMITTED = Instant.parse("2026-01-10T05:00:00Z");
    public static final Instant RESOLVED = Instant.parse("2026-01-10T06:00:00Z");
    public static final Instant AUTHORED = Instant.parse("2026-01-10T07:00:00Z");
    public static final Instant ARRIVED = Instant.parse("2026-01-10T08:00:00Z");

    public ScmDomainEvent.Event of(ActivityEventType type) {
        var context = context();
        var label = new ScmEventPayload.LabelData(1L, "label", "ffffff", null);
        var issueType = new ScmEventPayload.IssueTypeData("bug", "Bug", null);
        return switch (type) {
            case PULL_REQUEST_OPENED -> new ScmDomainEvent.PullRequestCreated(pullRequestData(), context);
            case PULL_REQUEST_MERGED -> new ScmDomainEvent.PullRequestMerged(pullRequestData(), context);
            case PULL_REQUEST_CLOSED -> new ScmDomainEvent.PullRequestClosed(pullRequestData(), false, context);
            case PULL_REQUEST_REOPENED -> new ScmDomainEvent.PullRequestReopened(pullRequestData(), context);
            case PULL_REQUEST_READY -> new ScmDomainEvent.PullRequestReady(pullRequestData(), context);
            case PULL_REQUEST_DRAFTED -> new ScmDomainEvent.PullRequestDrafted(pullRequestData(), context);
            case PULL_REQUEST_SYNCHRONIZED -> new ScmDomainEvent.PullRequestSynchronized(pullRequestData(), context);
            case PULL_REQUEST_LABELED -> new ScmDomainEvent.PullRequestLabeled(pullRequestData(), label, context);
            case PULL_REQUEST_UNLABELED -> new ScmDomainEvent.PullRequestUnlabeled(pullRequestData(), label, context);
            case REVIEW_APPROVED -> submitted(PullRequestReview.State.APPROVED);
            case REVIEW_CHANGES_REQUESTED -> submitted(PullRequestReview.State.CHANGES_REQUESTED);
            case REVIEW_COMMENTED -> submitted(PullRequestReview.State.COMMENTED);
            case REVIEW_UNKNOWN -> submitted(PullRequestReview.State.UNKNOWN);
            case REVIEW_DISMISSED ->
                new ScmDomainEvent.ReviewDismissed(reviewData(PullRequestReview.State.DISMISSED), context);
            case REVIEW_EDITED ->
                new ScmDomainEvent.ReviewEdited(reviewData(PullRequestReview.State.APPROVED), Set.of("body"), context);
            case COMMENT_CREATED -> new ScmDomainEvent.CommentCreated(commentData(), pullRequest, context);
            case COMMENT_UPDATED ->
                new ScmDomainEvent.CommentUpdated(commentData(), pullRequest, Set.of("body"), context);
            case COMMENT_DELETED -> new ScmDomainEvent.CommentDeleted(comment, pullRequest, null, context);
            case REVIEW_COMMENT_CREATED ->
                new ScmDomainEvent.ReviewCommentCreated(reviewCommentData(), pullRequest, context);
            case REVIEW_COMMENT_EDITED ->
                new ScmDomainEvent.ReviewCommentEdited(reviewCommentData(), pullRequest, Set.of("body"), context);
            case REVIEW_COMMENT_DELETED ->
                new ScmDomainEvent.ReviewCommentDeleted(reviewComment, pullRequest, null, context);
            case REVIEW_THREAD_RESOLVED ->
                new ScmDomainEvent.ReviewThreadResolved(threadData(PullRequestReviewThread.State.RESOLVED), context);
            case REVIEW_THREAD_UNRESOLVED ->
                new ScmDomainEvent.ReviewThreadUnresolved(
                        threadData(PullRequestReviewThread.State.UNRESOLVED), context);
            case ISSUE_CREATED -> new ScmDomainEvent.IssueCreated(issueData(), context);
            case ISSUE_CLOSED -> new ScmDomainEvent.IssueClosed(issueData(), "completed", context);
            case ISSUE_REOPENED -> new ScmDomainEvent.IssueReopened(issueData(), context);
            case ISSUE_DELETED -> new ScmDomainEvent.IssueDeleted(issue, context);
            case ISSUE_LABELED -> new ScmDomainEvent.IssueLabeled(issueData(), label, context);
            case ISSUE_UNLABELED -> new ScmDomainEvent.IssueUnlabeled(issueData(), label, context);
            case ISSUE_TYPED -> new ScmDomainEvent.IssueTyped(issueData(), issueType, context);
            case ISSUE_UNTYPED -> new ScmDomainEvent.IssueUntyped(issueData(), issueType, context);
            case COMMIT_CREATED ->
                new ScmDomainEvent.CommitCreated(
                        new ScmEventPayload.CommitData(
                                commit,
                                "c".repeat(40),
                                "Change",
                                AUTHORED,
                                1,
                                0,
                                1,
                                null,
                                author,
                                author,
                                repository.id()),
                        context);
        };
    }

    private ScmDomainEvent.ReviewSubmitted submitted(PullRequestReview.State state) {
        return new ScmDomainEvent.ReviewSubmitted(reviewData(state), context());
    }

    private EventContext context() {
        return new EventContext(
                UUID.randomUUID(),
                ARRIVED,
                workspace,
                repository,
                DataSource.WEBHOOK,
                null,
                "delivery",
                IdentityProviderType.GITHUB,
                reviewer,
                "source-key");
    }

    private ScmEventPayload.PullRequestData pullRequestData() {
        return new ScmEventPayload.PullRequestData(
                pullRequest,
                31,
                "Pull request",
                null,
                Issue.State.OPEN,
                false,
                false,
                1,
                0,
                1,
                null,
                repository,
                author,
                CREATED,
                UPDATED,
                CLOSED,
                MERGED,
                reviewer,
                null);
    }

    private ScmEventPayload.IssueData issueData() {
        return new ScmEventPayload.IssueData(
                issue,
                32,
                "Issue",
                null,
                Issue.State.OPEN,
                null,
                null,
                false,
                repository,
                author,
                null,
                null,
                List.of(),
                List.of(),
                CREATED,
                UPDATED,
                CLOSED);
    }

    private ScmEventPayload.ReviewData reviewData(PullRequestReview.State state) {
        return new ScmEventPayload.ReviewData(
                review, "Words", state, false, null, reviewer, true, pullRequest, SUBMITTED, UPDATED, repository.id());
    }

    private ScmEventPayload.CommentData commentData() {
        return new ScmEventPayload.CommentData(
                comment, "Words", null, reviewer, CREATED, UPDATED, pullRequest, repository.id());
    }

    private ScmEventPayload.ReviewCommentData reviewCommentData() {
        return new ScmEventPayload.ReviewCommentData(
                reviewComment,
                "Words",
                "src/Main.java",
                3,
                null,
                review,
                reviewer,
                CREATED,
                UPDATED,
                pullRequest,
                repository.id());
    }

    private ScmEventPayload.ReviewThreadData threadData(PullRequestReviewThread.State state) {
        return new ScmEventPayload.ReviewThreadData(reviewThread, state, "src/Main.java", 3, RESOLVED, pullRequest);
    }
}
