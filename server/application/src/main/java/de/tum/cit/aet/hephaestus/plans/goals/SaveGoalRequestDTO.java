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

        @Schema(description = "The key of the outcome. Without this field it stays. An empty text removes it")
        @Size(max = 64)
        @Storable
        @Nullable
        String outcome,

        @Schema(
                description =
                        "Whether the goal counts in every workspace. Without this field that stays, but an outcome"
                                + " that you choose keeps the goal in the workspace of the outcome")
        @Nullable
        Boolean everywhere) {}
