package de.tum.cit.aet.hephaestus.practices.review.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The review setup that a team project is offered: one version, which never changes what it names. */
public record TeamReviewSetupDTO(
        @Schema(description = "The setup. A member submits work for review with it.") @NonNull
        UUID id,

        @Schema(description = "The practice that reviews the team's work.", requiredMode = RequiredMode.REQUIRED)
        long practiceId) {}
