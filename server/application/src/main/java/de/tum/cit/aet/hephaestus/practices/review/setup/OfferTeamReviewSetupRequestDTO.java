package de.tum.cit.aet.hephaestus.practices.review.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

public record OfferTeamReviewSetupRequestDTO(
        @Schema(description = "A practice of the workspace that is in use.", requiredMode = RequiredMode.REQUIRED)
        @Positive
        long practiceId,

        @Schema(
                description = "A new id for each offer. The same id, team and practice again answers with the same"
                        + " setup.")
        @NonNull
        @NotNull
        UUID requestKey) {}
