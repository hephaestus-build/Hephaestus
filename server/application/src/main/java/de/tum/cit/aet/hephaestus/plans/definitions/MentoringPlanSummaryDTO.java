package de.tum.cit.aet.hephaestus.plans.definitions;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

record MentoringPlanSummaryDTO(
        @NonNull UUID id,

        @Schema(description = "The name in the draft. Absent while the draft has none") @Nullable
        String name,

        @NonNull MentoringPlanStatus status,
        @NonNull PlanAudience audience,
        @NonNull Instant updatedAt) {}
