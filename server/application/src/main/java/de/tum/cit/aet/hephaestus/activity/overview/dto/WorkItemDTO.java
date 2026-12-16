package de.tum.cit.aet.hephaestus.activity.overview.dto;

import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue.State;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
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

    public static WorkItemDTO from(ActivityWorkItems.WorkItem work) {
        return new WorkItemDTO(
                work.id(),
                work.pullRequest() ? WorkItemType.PULL_REQUEST : WorkItemType.ISSUE,
                work.number(),
                work.title(),
                work.state(),
                work.draft(),
                work.reviewDecision(),
                work.checks(),
                work.htmlUrl(),
                work.repository(),
                work.author(),
                work.createdAt(),
                work.updatedAt(),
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
