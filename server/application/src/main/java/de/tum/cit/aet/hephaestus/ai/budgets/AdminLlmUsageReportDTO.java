package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUnmeasuredUsageDTO;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Monthly spending on shared models for instance administrators")
public record AdminLlmUsageReportDTO(
        @NonNull @Schema(description = "Calendar month (UTC), ISO yyyy-MM", example = "2026-07")
        String month,

        @Nullable
        @Schema(
                description = "Display-only conversion when the instance has a display currency. "
                        + "Absent = show USD only. Applies to every USD amount in this response.")
        FxRateInfoDTO fx,

        @NonNull @Schema(description = "Shared model costs by organization, excluding installation-only calls")
        List<OrganizationUsageDTO> organizations,

        @NonNull @Schema(description = "Installation budget and all shared model costs for the selected month")
        InstallationUsageDTO installation) {

    public record OrganizationUsageDTO(
            @NonNull Long organizationId,
            @NonNull BigDecimal confirmedCostUsd,
            @NonNull LlmUnmeasuredUsageDTO unmeasured,
            boolean unknown) {}

    /** The current choice and the selected month's spend on all installation-funded calls. */
    public record InstallationUsageDTO(
            @Nullable @Schema(description = "Current monthly limit in USD. Null means no limit.")
            BigDecimal monthlyBudgetUsd,

            @NonNull @Schema(description = "Source of the current budget choice. NOT_CHOSEN means nobody set a budget.")
            InstallationBudgetChoice choice,

            @NonNull @Schema(description = "Confirmed cost in USD for the selected month, excluding upper bounds.")
            BigDecimal confirmedCostUsd,

            @NonNull @Schema(description = "Calls that count at their upper bound in the selected month.")
            LlmUnmeasuredUsageDTO unmeasured,

            @NonNull
            @Schema(description = "True if any call in the selected month has neither a price nor an upper bound.")
            Boolean unknown,

            @Nullable @Schema(description = "Next budget reset in UTC for the current month. Null for other months.")
            Instant resetsAt) {}

    public enum InstallationBudgetChoice {
        NOT_CHOSEN,
        UPGRADE,
        ADMIN
    }
}
