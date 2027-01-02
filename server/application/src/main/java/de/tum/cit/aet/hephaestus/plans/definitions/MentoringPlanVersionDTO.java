package de.tum.cit.aet.hephaestus.plans.definitions;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

record MentoringPlanVersionDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) int number,

        @NonNull @Schema(description = "When this version was published for the first time")
        Instant publishedAt,

        @NonNull PlanDocument plan) {}
