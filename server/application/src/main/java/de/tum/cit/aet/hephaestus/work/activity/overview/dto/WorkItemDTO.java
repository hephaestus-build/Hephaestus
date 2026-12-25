package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.hibernate.Hibernate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A pull request or issue, with what a developer needs to decide whether to open it. */
@Schema(description = "A pull request or issue")
public record WorkItemDTO(
        @NonNull @Schema(description = "Identifier of the pull request or issue")
        Long id,

        @NonNull @Schema(description = "Whether this is a pull request or an issue")
        WorkItemType type,

        @NonNull @Schema(description = "Number within the repository", example = "42")
        Integer number,

        @NonNull @Schema(description = "Title") String title,
        @NonNull @Schema(description = "Current state") State state,

        @NonNull @Schema(description = "Whether the pull request is a draft; false for issues")
        Boolean isDraft,

        @Nullable @Schema(description = "The pull request's review decision, when the provider reported one")
        ReviewDecision reviewDecision,

        @Nullable @Schema(description = "What the checks said about the pull request's current head, when known")
        CheckState checks,

        @Nullable @Schema(description = "Link to the pull request or issue on the provider")
        String htmlUrl,

        @Nullable @Schema(description = "The repository") RepositoryInfoDTO repository,
        @Nullable @Schema(description = "The author") UserInfoDTO author,

        @Nullable @Schema(description = "When it was created")
        Instant createdAt,

        @Nullable @Schema(description = "When it was last updated")
        Instant updatedAt,

        @Nullable
        @Schema(
                description = "The pull request's reviewers besides its author, where each review stands; only open"
                        + " work lists them")
        List<ReviewerDTO> reviewers,

        @Nullable
        @Schema(
                description = "The member's teams the pull request asks for a review; only team review requests list"
                        + " them")
        List<TeamRefDTO> requestedTeams) {

    public enum WorkItemType {
        PULL_REQUEST,
        ISSUE
    }

    @Schema(description = "A pull request or issue, with what a link to it shows")
    public record ActivityWorkReferenceDTO(
            @NonNull WorkItemType type,
            @NonNull Integer number,
            @NonNull String title,
            @NonNull State state,
            @NonNull Boolean isDraft,
            @Nullable String htmlUrl,
            @NonNull ActivityRepositoryDTO repository) {

        /** From stored names, so that a query needs no type of the mirror. */
        public static ActivityWorkReferenceDTO of(
                String type,
                int number,
                String title,
                String state,
                boolean draft,
                @Nullable String htmlUrl,
                ActivityRepositoryDTO repository) {
            return new ActivityWorkReferenceDTO(
                    WorkItemType.valueOf(type), number, title, State.valueOf(state), draft, htmlUrl, repository);
        }
    }

    /** The work, or null when it is gone or was deleted upstream. */
    public static @Nullable WorkItemDTO fromAvailable(@Nullable Issue work) {
        return work == null || work.getDeletedAt() != null ? null : from(work);
    }

    public static WorkItemDTO from(Issue work) {
        // SINGLE_TABLE: a proxy of Issue is never instanceof PullRequest, even when the row is one.
        if (Hibernate.unproxy(work) instanceof PullRequest pullRequest) {
            // A check state observed for an earlier head says nothing about the current one.
            boolean checksCurrent = pullRequest.getHeadCheckSha() != null
                    && Objects.equals(pullRequest.getHeadCheckSha(), pullRequest.getHeadRefOid());
            return new WorkItemDTO(
                    pullRequest.getId(),
                    WorkItemType.PULL_REQUEST,
                    pullRequest.getNumber(),
                    pullRequest.getTitle(),
                    pullRequest.getState(),
                    pullRequest.isDraft(),
                    pullRequest.getReviewDecision(),
                    checksCurrent ? pullRequest.getHeadCheckState() : null,
                    pullRequest.getHtmlUrl(),
                    RepositoryInfoDTO.fromRepositoryWithoutLabels(pullRequest.getRepository()),
                    UserInfoDTO.fromUser(pullRequest.getAuthor()),
                    pullRequest.getCreatedAt(),
                    pullRequest.getUpdatedAt(),
                    null,
                    null);
        }
        return new WorkItemDTO(
                work.getId(),
                WorkItemType.ISSUE,
                work.getNumber(),
                work.getTitle(),
                work.getState(),
                false,
                null,
                null,
                work.getHtmlUrl(),
                RepositoryInfoDTO.fromRepositoryWithoutLabels(work.getRepository()),
                UserInfoDTO.fromUser(work.getAuthor()),
                work.getCreatedAt(),
                work.getUpdatedAt(),
                null,
                null);
    }

    public WorkItemDTO withRequestedTeams(List<TeamRefDTO> requestedTeams) {
        return new WorkItemDTO(
                id,
                type,
                number,
                title,
                state,
                isDraft,
                reviewDecision,
                checks,
                htmlUrl,
                repository,
                author,
                createdAt,
                updatedAt,
                reviewers,
                requestedTeams);
    }

    public WorkItemDTO withReviewers(List<ReviewerDTO> reviewers) {
        return new WorkItemDTO(
                id,
                type,
                number,
                title,
                state,
                isDraft,
                reviewDecision,
                checks,
                htmlUrl,
                repository,
                author,
                createdAt,
                updatedAt,
                reviewers,
                requestedTeams);
    }
}
