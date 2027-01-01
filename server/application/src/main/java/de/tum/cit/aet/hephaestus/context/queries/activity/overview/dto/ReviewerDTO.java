package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Someone reviewing a pull request, and where their review stands")
public record ReviewerDTO(
        @NonNull @Schema(description = "The reviewer") UserInfoDTO user,

        @NonNull
        @Schema(
                description = "REQUESTED while a review is asked of them, otherwise the verdict of their latest review"
                        + " that was not dismissed")
        ReviewerState state,

        @Nullable Instant requestedAt,
        @Nullable UserInfoDTO requestedBy) {

    /** Declared in the order reviewers are listed: who holds the pull request up comes first. */
    public enum ReviewerState {
        CHANGES_REQUESTED,
        APPROVED,
        COMMENTED,
        REQUESTED
    }
}
