package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

@Schema(description = "Replaces the settings for personal conversations as a whole: an absent field clears its value")
public record UpdatePersonalAiSettingsRequestDTO(
        @Nullable Long inHouseModelId,

        @Nullable Long cloudModelId,

        @Nullable @DecimalMin("0") @Digits(integer = 8, fraction = 2)
        BigDecimal monthlyBudgetUsd,

        @Nullable @DecimalMin("0") @Digits(integer = 8, fraction = 2)
        BigDecimal personMonthlyBudgetUsd) {}
