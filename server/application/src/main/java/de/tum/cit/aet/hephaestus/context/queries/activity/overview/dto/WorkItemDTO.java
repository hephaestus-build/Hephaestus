package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork.State;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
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

        @NonNull @Schema(description = "Current state") State state,

        @NonNull @Schema(description = "Whether the pull request is a draft; false for issues")
        Boolean isDraft,

        @Nullable @Schema(description = "The pull request's review decision, when the provider reported one")
        ReviewDecision reviewDecision,

        @Nullable @Schema(description = "What the checks said about the pull request's current head, when known")
        CheckState checks,

        @Nullable @Schema(description = "The repository") RepositoryInfoDTO repository,
        @Nullable @Schema(description = "The author") UserInfoDTO author,

        @Nullable @Schema(description = "When it was created")
        Instant createdAt,

        @Nullable @Schema(description = "When it was last updated")
        Instant updatedAt,

        @Nullable @Schema(description = "The pull request's reviewers besides its author, where each review stands")
        List<ReviewerDTO> reviewers,

        @Nullable @Schema(description = "Teams asked to review. The personal review queue lists the member's teams.")
        List<TeamRefDTO> requestedTeams,

        @NonNull ProviderReference reference) {

    public enum WorkItemType {
        PULL_REQUEST,
        ISSUE
    }
}
