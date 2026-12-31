package de.tum.cit.aet.hephaestus.work.integrations.github.events;

import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.Label;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.integrations.github.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What an event says of one of GitHub's rows. It is read while the row is attached, so a listener meets no lazy link. */
public final class GitHubPayloads {

    private static final Logger log = LoggerFactory.getLogger(GitHubPayloads.class);

    private GitHubPayloads() {}

    public static ScmEventPayload.IssueData issueData(Issue issue) {
        return new ScmEventPayload.IssueData(
                issue.getId(),
                issue.getNumber(),
                issue.getTitle(),
                issue.getBody(),
                state(issue.getState()),
                issue.getStateReason() != null ? issue.getStateReason().name() : null,
                issue.getHtmlUrl(),
                issue.isPullRequest(),
                issue.requireRepository().ref(),
                issue.getAuthor() != null ? issue.getAuthor().getId() : null,
                issue.getIssueType() != null ? issue.getIssueType().getName() : null,
                issue.getMilestone() != null ? issue.getMilestone().getTitle() : null,
                issue.getLabels().stream().map(Label::getName).toList(),
                issue.getAssignees().stream()
                        .map(User::getLogin)
                        .filter(Objects::nonNull)
                        .toList(),
                issue.getCreatedAt(),
                issue.getUpdatedAt(),
                issue.getClosedAt());
    }

    public static ScmEventPayload.PullRequestData pullRequestData(PullRequest pr) {
        return new ScmEventPayload.PullRequestData(
                pr.getId(),
                pr.getNumber(),
                pr.getTitle(),
                pr.getBody(),
                state(pr.getState()),
                pr.isDraft(),
                pr.isMerged(),
                pr.getAdditions(),
                pr.getDeletions(),
                pr.getChangedFiles(),
                pr.getHtmlUrl(),
                pr.requireRepository().ref(),
                pr.getAuthor() != null ? pr.getAuthor().getId() : null,
                pr.getCreatedAt(),
                pr.getUpdatedAt(),
                pr.getClosedAt(),
                pr.getMergedAt(),
                pr.getMergedBy() != null ? pr.getMergedBy().getId() : null,
                pr.getHeadRefOid());
    }

    public static ScmEventPayload.LabelData labelData(Label label) {
        return new ScmEventPayload.LabelData(label.getId(), label.getName(), label.getColor(), label.getDescription());
    }

    public static ScmEventPayload.MilestoneData milestoneData(Milestone milestone) {
        return new ScmEventPayload.MilestoneData(
                milestone.getId(),
                milestone.getNumber(),
                milestone.getTitle(),
                milestone.getDescription(),
                de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone.State.valueOf(
                        milestone.getState().name()));
    }

    public static ScmEventPayload.IssueTypeData issueTypeData(IssueType issueType) {
        return new ScmEventPayload.IssueTypeData(
                issueType.getNativeId(), issueType.getName(), issueType.getDescription());
    }

    public static ScmEventPayload.CommentData commentData(IssueComment comment) {
        return new ScmEventPayload.CommentData(
                comment.getId(),
                comment.getBody(),
                comment.getHtmlUrl(),
                comment.getAuthor() != null ? comment.getAuthor().getId() : null,
                comment.getCreatedAt(),
                comment.getUpdatedAt(),
                comment.getIssue() != null ? comment.getIssue().getId() : null,
                comment.getIssue() != null && comment.getIssue().getRepository() != null
                        ? comment.getIssue().getRepository().getId()
                        : null);
    }

    public static Optional<ScmEventPayload.ReviewData> reviewData(PullRequestReview review) {
        PullRequest pr = review.getPullRequest();
        if (pr == null) {
            log.debug("Cannot create ReviewData: pullRequest is null for reviewId={}", review.getId());
            return Optional.empty();
        }
        return Optional.of(new ScmEventPayload.ReviewData(
                review.getId(),
                review.getBody(),
                de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview.State.valueOf(
                        review.getState().name()),
                review.isDismissed(),
                review.getHtmlUrl(),
                review.getAuthor() != null ? review.getAuthor().getId() : null,
                review.getAuthor() != null && review.getAuthor().getType() == User.Type.USER,
                pr.getId(),
                review.getSubmittedAt(),
                review.getUpdatedAt(),
                pr.getRepository() != null ? pr.getRepository().getId() : null));
    }

    public static ScmEventPayload.ReviewCommentData reviewCommentData(PullRequestReviewComment comment) {
        PullRequest pr = comment.getReview() != null ? comment.getReview().getPullRequest() : comment.getPullRequest();
        return new ScmEventPayload.ReviewCommentData(
                comment.getId(),
                comment.getBody(),
                comment.getPath(),
                comment.getLine(),
                comment.getHtmlUrl(),
                comment.getReview() != null ? comment.getReview().getId() : null,
                comment.getAuthor() != null ? comment.getAuthor().getId() : null,
                comment.getCreatedAt(),
                comment.getUpdatedAt(),
                pr != null ? pr.getId() : null,
                pr != null && pr.getRepository() != null ? pr.getRepository().getId() : null);
    }

    public static Optional<ScmEventPayload.ReviewThreadData> reviewThreadData(PullRequestReviewThread thread) {
        PullRequest pr = thread.getPullRequest();
        if (pr == null) {
            log.debug("Cannot create ReviewThreadData: pullRequest is null for threadId={}", thread.getId());
            return Optional.empty();
        }
        return Optional.of(new ScmEventPayload.ReviewThreadData(
                thread.getId(),
                de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread.State.valueOf(
                        thread.getState().name()),
                thread.getPath(),
                thread.getLine(),
                thread.getResolvedAt(),
                pr.getId()));
    }

    public static ScmEventPayload.TeamData teamData(Team team) {
        return new ScmEventPayload.TeamData(
                team.getId(), team.getName(), team.getDescription(), team.getOrganizationLogin(), team.getHtmlUrl());
    }

    /** The shared records still name the states of the shared rows. */
    private static de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State state(Issue.State state) {
        return de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.valueOf(state.name());
    }
}
