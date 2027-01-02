package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A field that the change leaves out stays. */
public record SaveGoalRequestDTO(
        @Positive @Schema(description = "The revision that you change", requiredMode = Schema.RequiredMode.REQUIRED)
        long revision,

        Goal.@NonNull @NotNull State state,

        @Schema(description = "The goal in your own words. Without this field they stay. An empty text removes them")
        @Storable
        @Nullable
        String words,

        @Schema(
                description =
                        "Without this field the outcome stays. An empty text removes it. For another outcome, add a"
                                + " new goal in its workspace")
        @Size(max = 0)
        @Storable
        @Nullable
        String outcome,

        @Schema(description = "Whether the goal counts in every workspace. Without this field that stays") @Nullable
        Boolean everywhere) {}
