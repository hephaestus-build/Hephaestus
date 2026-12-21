package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The instance-admin cross-tenant rollup for one month. An envelope rather than a bare array because
 * {@code month} and {@code fx} are facts about the request, not about any workspace in it.
 */
@Schema(description = "Instance-admin per-workspace month rollup (metadata only, no tenant content)")
public record AdminLlmUsageReportDTO(
        @NonNull @Schema(description = "Calendar month (UTC), ISO yyyy-MM", example = "2026-07")
        String month,

        @Nullable
        @Schema(
                description = "Display-only conversion when the instance has a display currency. "
                        + "Absent = show USD only. Applies to every USD amount in this response.")
        FxRateInfoDTO fx,

        @NonNull @Schema(description = "One row per workspace, including workspaces with no ledger activity this month")
        List<AdminWorkspaceLlmUsageDTO> workspaces,

        @NonNull InstallationUsageDTO installation) {

    /** The current choice and the selected month's spend on instance model tests and report drafts. */
    public record InstallationUsageDTO(
            @Nullable BigDecimal monthlyBudgetUsd,
            @NonNull InstallationBudgetChoice choice,
            @NonNull BigDecimal confirmedCostUsd,
            @NonNull LlmUnmeasuredUsageDTO unmeasured,
            @NonNull Boolean unknown,
            @NonNull Instant resetsAt) {}

    public enum InstallationBudgetChoice {
        NOT_CHOSEN,
        UPGRADE,
        ADMIN
    }
}
