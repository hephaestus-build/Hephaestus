package de.tum.cit.aet.hephaestus.mentor.feedback;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;

record MentoringDeliverySummary(
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<MentoringDeliveryFailure> openFailures,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<MentoringPostedDay> postedByDay,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<MentoringDeliveryOutcome> publicOutcomes) {}
