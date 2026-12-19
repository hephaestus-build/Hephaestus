package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** Every key is required, also as null: a client that leaves one out is refused, and never clears a value by accident. */
@Schema(description = "Replaces the settings for personal conversations as a whole: null clears a value")
public record UpdatePersonalAiSettingsRequestDTO(
        @JsonProperty(required = true) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Long inHouseModelId,

        @JsonProperty(required = true) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Long cloudModelId,

        @JsonProperty(required = true)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @Nullable
        @DecimalMin("0")
        @Digits(integer = 8, fraction = 2)
        BigDecimal monthlyBudgetUsd,

        @JsonProperty(required = true)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @Nullable
        @DecimalMin("0")
        @Digits(integer = 8, fraction = 2)
        BigDecimal personMonthlyBudgetUsd) {}
