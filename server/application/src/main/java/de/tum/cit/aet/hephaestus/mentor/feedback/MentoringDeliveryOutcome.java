package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

record MentoringDeliveryOutcome(
        @Schema(requiredMode = RequiredMode.REQUIRED) FeedbackState state,
        @Schema(requiredMode = RequiredMode.REQUIRED) long currentCount,
        @Schema(requiredMode = RequiredMode.REQUIRED) long previousCount) {}
