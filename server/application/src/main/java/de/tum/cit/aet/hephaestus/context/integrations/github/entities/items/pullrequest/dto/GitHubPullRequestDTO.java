package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DateTimeUtils.toInstant;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DateTimeUtils.uriToString;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHMergeStateStatus;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHMergeableState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewDecision;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHReviewRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHReviewRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollup;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeam;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHUserConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.MergeStateStatus;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Domain DTO for GitHub pull requests.
 * <p>
 * This is the unified model used by both GraphQL sync and webhook handlers.
 * It can be constructed from any source (GraphQL, REST, webhook payload).
 *
 * @param body null when the description is empty: REST sends null for it and GraphQL an empty text
 * @param isMerged whether the pull request is merged. The payloads of a review, a review comment and a review thread
 *     carry only {@code merged_at}, and GitHub sets that on a merge alone.
 * @param additions null, like the other counts, when the payload does not carry it
 * @param mergeCommitInfo merge commit metadata extracted from GraphQL. Null when the PR is not merged or when
 *     created from webhook payloads (which only provide the SHA via {@code mergeCommitSha}).
 * @param headChecks what the checks said about the head, from GraphQL; null when the source did not read it (a
 *     webhook payload), which leaves the stored check state alone.
 * @param closingIssueNumbers the numbers of this repository's issues GitHub lists as closing candidates for the
 *     pull request, from GraphQL; null when the source did not read them, which leaves the stored set alone.
 * @param requestedTeams the teams asked to review: every
 *     <a href="https://docs.github.com/en/webhooks/webhook-events-and-payloads#pull_request">pull_request
 *     webhook</a> payload and every sync lists them all, so a team no longer listed is no longer asked. Null when
 *     the source did not read them, which leaves the stored set alone.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubPullRequestDTO(
        @JsonProperty("id") @Nullable Long id,
        @JsonProperty("database_id") @Nullable Long databaseId,
        @JsonProperty("node_id") String nodeId,
        @JsonProperty("number") int number,
        @JsonProperty("title") String title,
        @JsonProperty("body") @Nullable String body,
        @JsonProperty("state") @Nullable String state,
        @JsonProperty("html_url") @Nullable String htmlUrl,
        @JsonProperty("created_at") @Nullable Instant createdAt,
        @JsonProperty("updated_at") @Nullable Instant updatedAt,
        @JsonProperty("closed_at") @Nullable Instant closedAt,
        @JsonProperty("merged_at") @Nullable Instant mergedAt,
        @JsonProperty("merged_by") @Nullable GitHubUserDTO mergedBy,
        @JsonProperty("merge_commit_sha") @Nullable String mergeCommitSha,
        @JsonProperty("draft") @Nullable Boolean isDraft,
        @JsonProperty("merged") boolean isMerged,
        @JsonProperty("mergeable") @Nullable String mergeable,
        @JsonProperty("locked") boolean locked,
        @JsonProperty("additions") @Nullable Integer additions,
        @JsonProperty("deletions") @Nullable Integer deletions,
        @JsonProperty("changed_files") @Nullable Integer changedFiles,
        @JsonProperty("commits") @Nullable Integer commits,
        @JsonProperty("comments") @Nullable Integer commentsCount,
        @JsonProperty("review_comments") int reviewCommentsCount,
        @JsonProperty("user") @Nullable GitHubUserDTO author,
        @JsonProperty("assignees") @Nullable List<GitHubUserDTO> assignees,
        @JsonProperty("requested_reviewers") @Nullable List<GitHubUserDTO> requestedReviewers,
        @JsonProperty("labels") @Nullable List<GitHubLabelDTO> labels,
        @JsonProperty("milestone") @Nullable GitHubMilestoneDTO milestone,
        @JsonProperty("head") @Nullable GitHubBranchRefDTO head,
        @JsonProperty("base") @Nullable GitHubBranchRefDTO base,
        @JsonProperty("repository") @Nullable GitHubRepositoryRefDTO repository,
        // GraphQL-only fields
        @Nullable ReviewDecision reviewDecision,
        @Nullable MergeStateStatus mergeStateStatus,
        @Nullable Boolean isMergeable,
        boolean maintainerCanModify,
        @Nullable MergeCommitInfo mergeCommitInfo,
        @Nullable HeadChecks headChecks,
        @Nullable List<Integer> closingIssueNumbers,
        @JsonProperty("requested_teams") @Nullable List<GitHubTeamRefDTO> requestedTeams) {
    public GitHubPullRequestDTO {
        isMerged = isMerged || mergedAt != null;
        body = body == null || body.isEmpty() ? null : body;
    }

    /**
     * The pull request as a comment on it states it. GitHub describes it as an issue: with the id of the issue, and
     * without branches, the size of the change, or whether it was merged.
     */
    public static GitHubPullRequestDTO fromIssue(GitHubIssueDTO issue) {
        return new GitHubPullRequestDTO(
                null,
                issue.getDatabaseId(),
                Objects.requireNonNullElse(issue.nodeId(), ""),
                issue.number(),
                Objects.requireNonNullElse(issue.title(), ""),
                issue.body(),
                issue.state(),
                issue.htmlUrl(),
                issue.createdAt(),
                issue.updatedAt(),
                issue.closedAt(),
                null,
                null,
                null,
                null,
                false,
                null,
                issue.locked(),
                null,
                null,
                null,
                null,
                issue.commentsCount(),
                0,
                issue.author(),
                issue.assignees(),
                null,
                issue.labels(),
                issue.milestone(),
                null,
                null,
                issue.repository(),
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null);
    }

    /** A team asked to review, by GitHub's database id. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubTeamRefDTO(
            @JsonProperty("id") @Nullable Long id) {}

    /** The GitHub ids of the teams asked to review; null when the source did not read them. */
    public @Nullable List<Long> requestedTeamIds() {
        if (requestedTeams == null) {
            return null;
        }
        return requestedTeams.stream()
                .map(GitHubTeamRefDTO::id)
                .filter(Objects::nonNull)
                .toList();
    }

    /** The head the checks were observed for, and their rolled-up state. */
    public record HeadChecks(String sha, CheckState state) {}

    /**
     * Merge commit metadata from GraphQL PR queries. All flat fields on the
     * Commit type — zero additional rate limit cost.
     */
    public record MergeCommitInfo(
            String sha,
            @Nullable String message,
            @Nullable String messageBody,
            @Nullable String url,
            @Nullable Instant authoredDate,
            @Nullable Instant committedDate,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles,
            @Nullable String authorLogin,
            @Nullable String committerLogin,
            @Nullable String authorEmail,
            @Nullable String committerEmail) {}

    /**
     * Get the database ID, preferring databaseId over id for GraphQL responses.
     */
    public @Nullable Long getDatabaseId() {
        return databaseId != null ? databaseId : id;
    }

    // STATIC FACTORY METHODS FOR GRAPHQL RESPONSES

    /**
     * Creates a GitHubPullRequestDTO from a GraphQL GHPullRequest model.
     *
     * @param pr the GraphQL GHPullRequest (may be null)
     * @return GitHubPullRequestDTO or null if pr is null
     */
    @Nullable
    public static GitHubPullRequestDTO fromPullRequest(@Nullable GHPullRequest pr) {
        if (pr == null) {
            return null;
        }

        boolean isMerged = pr.getMergedAt() != null;

        // Extract commits count from connection
        Integer commitsCount = pr.getCommits() == null ? null : pr.getCommits().getTotalCount();
        List<GHReviewRequest> reviewRequests = readWhole(pr.getReviewRequests(), "PR #" + pr.getNumber());

        return new GitHubPullRequestDTO(
                null,
                toLong(pr.getFullDatabaseId()),
                pr.getId(),
                pr.getNumber(),
                pr.getTitle(),
                pr.getBody(),
                convertState(pr.getState()),
                uriToString(pr.getUrl()),
                toInstant(pr.getCreatedAt()),
                toInstant(pr.getUpdatedAt()),
                toInstant(pr.getClosedAt()),
                toInstant(pr.getMergedAt()),
                GitHubUserDTO.fromActor(pr.getMergedBy()),
                pr.getMergeCommit() != null ? pr.getMergeCommit().getOid() : null,
                pr.getIsDraft(),
                isMerged,
                null, // mergeable
                pr.getLocked(),
                pr.getAdditions(),
                pr.getDeletions(),
                pr.getChangedFiles(),
                commitsCount,
                null, // the query does not read the comment count
                0, // review comments count
                GitHubUserDTO.fromActor(pr.getAuthor()),
                extractAssignees(pr.getAssignees(), "PR #" + pr.getNumber()),
                requestedReviewers(reviewRequests),
                GitHubLabelDTO.fromLabelConnection(pr.getLabels(), "PR #" + pr.getNumber()),
                GitHubMilestoneDTO.fromMilestone(pr.getMilestone()),
                new GitHubBranchRefDTO(pr.getHeadRefName(), pr.getHeadRefOid(), null),
                new GitHubBranchRefDTO(pr.getBaseRefName(), pr.getBaseRefOid(), null),
                null,
                // GraphQL-only fields
                convertReviewDecision(pr.getReviewDecision()),
                convertMergeStateStatus(pr.getMergeStateStatus()),
                convertMergeableState(pr.getMergeable()),
                pr.getMaintainerCanModify(),
                extractMergeCommitInfo(pr),
                extractHeadChecks(pr),
                extractClosingIssueNumbers(pr),
                requestedTeams(reviewRequests));
    }

    /**
     * The status check rollup of the head commit as one {@link CheckState}: EXPECTED and PENDING
     * are still pending, ERROR and FAILURE failed, and a head with no rollup has no checks.
     */
    @Nullable
    static HeadChecks extractHeadChecks(GHPullRequest pr) {
        if (pr.getCommits() == null || pr.getCommits().getNodes() == null) {
            return null;
        }
        for (GHPullRequestCommit node : pr.getCommits().getNodes()) {
            if (node == null || node.getCommit() == null || node.getCommit().getOid() == null) {
                continue;
            }
            GHStatusCheckRollup rollup = node.getCommit().getStatusCheckRollup();
            return new HeadChecks(node.getCommit().getOid(), toCheckState(rollup == null ? null : rollup.getState()));
        }
        return null;
    }

    static CheckState toCheckState(@Nullable GHStatusState state) {
        if (state == null) {
            return CheckState.NONE;
        }
        return switch (state) {
            case SUCCESS -> CheckState.SUCCESS;
            case ERROR, FAILURE -> CheckState.FAILURE;
            case EXPECTED, PENDING -> CheckState.PENDING;
        };
    }

    /**
     * The closing references that point at this repository's own issues. A reference into another
     * repository is dropped here: the record holds this repository's issues, and a number from
     * elsewhere would resolve to the wrong one.
     */
    @Nullable
    static List<Integer> extractClosingIssueNumbers(GHPullRequest pr) {
        if (pr.getClosingIssuesReferences() == null
                || pr.getClosingIssuesReferences().getNodes() == null
                || pr.getClosingIssuesReferences().getPageInfo() == null
                || !Boolean.FALSE.equals(
                        pr.getClosingIssuesReferences().getPageInfo().getHasNextPage())) {
            return null;
        }
        String ownRepository =
                pr.getRepository() == null ? null : pr.getRepository().getNameWithOwner();
        List<Integer> numbers = new ArrayList<>();
        for (GHIssue issue : pr.getClosingIssuesReferences().getNodes()) {
            if (issue == null) return null;
            String repository =
                    issue.getRepository() == null ? null : issue.getRepository().getNameWithOwner();
            if (ownRepository == null || ownRepository.equals(repository)) {
                numbers.add(issue.getNumber());
            }
        }
        return numbers;
    }

    /**
     * Extracts merge commit metadata from a GraphQL PullRequest.
     * All fields are flat on the Commit type — zero additional rate limit cost.
     */
    @Nullable
    private static MergeCommitInfo extractMergeCommitInfo(GHPullRequest pr) {
        var mc = pr.getMergeCommit();
        if (mc == null) {
            return null;
        }

        // R1: Use messageHeadline (subject) and messageBody directly from GraphQL
        // instead of splitting the full message manually.
        // Default to empty string if null — git.commit.message is NOT NULL.
        String subject = mc.getMessageHeadline();
        if (subject == null || subject.isBlank()) {
            subject = "";
        } else {
            subject = subject.trim();
            // Truncate subject to fit varchar(1024)
            if (subject.length() > 1024) {
                subject = subject.substring(0, 1024);
            }
        }
        String body = mc.getMessageBody();
        if (body != null) {
            body = body.trim();
            if (body.isEmpty()) {
                body = null;
            }
        }

        return new MergeCommitInfo(
                mc.getOid(),
                subject,
                body,
                uriToString(mc.getUrl()),
                toInstant(mc.getAuthoredDate()),
                toInstant(mc.getCommittedDate()),
                mc.getAdditions(),
                mc.getDeletions(),
                mc.getChangedFilesIfAvailable(),
                mc.getAuthor() != null && mc.getAuthor().getUser() != null
                        ? mc.getAuthor().getUser().getLogin()
                        : null,
                mc.getCommitter() != null && mc.getCommitter().getUser() != null
                        ? mc.getCommitter().getUser().getLogin()
                        : null,
                mc.getAuthor() != null ? mc.getAuthor().getEmail() : null,
                mc.getCommitter() != null ? mc.getCommitter().getEmail() : null);
    }

    // CONVERSION HELPERS

    @Nullable
    private static ReviewDecision convertReviewDecision(@Nullable GHPullRequestReviewDecision decision) {
        if (decision == null) {
            return null;
        }
        return switch (decision) {
            case APPROVED -> ReviewDecision.APPROVED;
            case CHANGES_REQUESTED -> ReviewDecision.CHANGES_REQUESTED;
            case REVIEW_REQUIRED -> ReviewDecision.REVIEW_REQUIRED;
        };
    }

    /**
     * Maps GraphQL GHMergeStateStatus to our domain model.
     *
     * <p>Note: The DRAFT status is deprecated by GitHub but still returned in the schema.
     * We map it to BLOCKED since draft PRs are effectively blocked from merging.
     */
    @Nullable
    @SuppressWarnings("deprecation") // DRAFT is deprecated but still in the schema
    private static MergeStateStatus convertMergeStateStatus(GHMergeStateStatus status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case BEHIND -> MergeStateStatus.BEHIND;
            case BLOCKED -> MergeStateStatus.BLOCKED;
            case CLEAN -> MergeStateStatus.CLEAN;
            case DIRTY -> MergeStateStatus.DIRTY;
            case DRAFT -> MergeStateStatus.BLOCKED; // DRAFT is deprecated, map to BLOCKED
            case HAS_HOOKS -> MergeStateStatus.HAS_HOOKS;
            case UNKNOWN -> MergeStateStatus.UNKNOWN;
            case UNSTABLE -> MergeStateStatus.UNSTABLE;
        };
    }

    @Nullable
    private static Boolean convertMergeableState(@Nullable GHMergeableState state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case MERGEABLE -> true;
            case CONFLICTING -> false;
            case UNKNOWN -> null;
        };
    }

    @Nullable
    private static Long toLong(@Nullable BigInteger value) {
        if (value == null) {
            return null;
        }
        return value.longValueExact();
    }

    @Nullable
    private static String convertState(@Nullable GHPullRequestState state) {
        if (state == null) {
            return null; // Let processor handle missing state with appropriate logging
        }
        return state.name().toLowerCase(Locale.ROOT);
    }

    private static List<GitHubUserDTO> extractAssignees(@Nullable GHUserConnection connection, String context) {
        if (connection == null || connection.getNodes() == null) {
            return Collections.emptyList();
        }
        List<GitHubUserDTO> result = connection.getNodes().stream()
                .map(GitHubUserDTO::fromUser)
                .filter(Objects::nonNull)
                .toList();
        GraphQlConnectionOverflowDetector.check("assignees", result.size(), connection.getTotalCount(), context);
        return result;
    }

    /**
     * The review requests, or null when they were not read, or not read whole: a list cut short by
     * {@code reviewRequests(first: 100)} would take the rest off the pull request. GitHub counts every request, teams,
     * bots and mannequins included, so every node counts.
     */
    private static @Nullable List<GHReviewRequest> readWhole(
            @Nullable GHReviewRequestConnection connection, String context) {
        if (connection == null || connection.getNodes() == null) {
            return null;
        }
        if (GraphQlConnectionOverflowDetector.check(
                "reviewRequests", connection.getNodes().size(), connection.getTotalCount(), context)) {
            return null;
        }
        return connection.getNodes();
    }

    /** The people among the review requests; null when the requests were not read whole. */
    private static @Nullable List<GitHubUserDTO> requestedReviewers(@Nullable List<GHReviewRequest> requests) {
        if (requests == null) {
            return null;
        }
        return requests.stream()
                .map(GHReviewRequest::getRequestedReviewer)
                .filter(reviewer -> reviewer instanceof GHUser)
                .map(reviewer -> GitHubUserDTO.fromUser((GHUser) reviewer))
                .filter(Objects::nonNull)
                .toList();
    }

    /** The teams among the review requests; null when the requests were not read whole. */
    private static @Nullable List<GitHubTeamRefDTO> requestedTeams(@Nullable List<GHReviewRequest> requests) {
        if (requests == null) {
            return null;
        }
        return requests.stream()
                .map(GHReviewRequest::getRequestedReviewer)
                .filter(reviewer -> reviewer instanceof GHTeam)
                .map(reviewer -> ((GHTeam) reviewer).getDatabaseId())
                .filter(Objects::nonNull)
                .map(databaseId -> new GitHubTeamRefDTO(databaseId.longValue()))
                .toList();
    }
}
