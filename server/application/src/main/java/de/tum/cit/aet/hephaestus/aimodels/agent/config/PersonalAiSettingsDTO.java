package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What the instance provides for questions that people ask outside a workspace")
public record PersonalAiSettingsDTO(
        @Nullable @Schema(description = "The in-house model that answers; absent when none is chosen")
        Long inHouseModelId,

        @Nullable @Schema(description = "The cloud model that answers; absent when none is chosen")
        Long cloudModelId,

        @Nullable
        @Schema(
                description = "What all personal conversations together may cost in one UTC month, in USD. Absent turns"
                        + " them off; 0 pauses them.")
        BigDecimal monthlyBudgetUsd,

        @Nullable
        @Schema(
                description = "What one person's conversations may cost of that budget in one UTC month, in USD. Absent"
                        + " turns them off; 0 pauses them.")
        BigDecimal personMonthlyBudgetUsd,

        @NonNull @Schema(description = "The models that can be chosen, and each chosen one even when it no longer can")
        List<ModelDTO> models,

        @NonNull @Schema(description = "The revision that a change must name in If-Match")
        String etag) {
    @Schema(name = "PersonalAiModel", description = "A model of the instance, as personal conversations can use it")
    public record ModelDTO(
            @NonNull Long id,

            @NonNull String displayName,

            @NonNull @Schema(description = "Who runs the model, as its provider connection declares it now")
            DataHandlingTier tier,

            @Nullable @Schema(description = "Why the model cannot answer now; absent when it can")
            PersonalModelProblem problem) {}
}
