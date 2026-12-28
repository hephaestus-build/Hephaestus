package de.tum.cit.aet.hephaestus.mentor.feedback;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;

record MentoringDeliveryFailure(
        @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED) String description,
        @Schema(requiredMode = RequiredMode.REQUIRED) int count,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant oldestFailure) {}
