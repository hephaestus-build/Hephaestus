package de.tum.cit.aet.hephaestus.mentor.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

record MentoringPlanSummaryDTO(
        @NonNull UUID id,

        @Schema(description = "The name in the draft. Absent while the draft has none") @Nullable
        String name,

        @NonNull MentoringPlanStatus status,
        @NonNull PlanAudience audience,

        @Schema(description = "The number of milestones in the draft")
        int draftMilestones,

        @Schema(
                description = "The start date in the draft, when set",
                implementation = String.class,
                example = "2027-01-04")
        @Nullable
        LocalDate draftStartsOn,

        @Schema(
                description = "The end date in the draft, when set",
                implementation = String.class,
                example = "2027-02-14")
        @Nullable
        LocalDate draftEndsOn,

        @NonNull Instant updatedAt) {}
