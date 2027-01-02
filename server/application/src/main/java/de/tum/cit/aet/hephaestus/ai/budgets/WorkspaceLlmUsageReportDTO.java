package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUnmeasuredUsageDTO;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageByDayDTO;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageByJobTypeDTO;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One calendar month of one workspace's LLM spend. See {@code package-info} for the two-purse model. */
@Schema(description = "One calendar month of a workspace's LLM spend, rolled up from the usage ledger")
public record WorkspaceLlmUsageReportDTO(
        @NonNull @Schema(description = "Calendar month (UTC), ISO yyyy-MM", example = "2026-07")
        String month,

        @Nullable
        @Schema(
                description = "Monthly cap in USD on spend the host pays for (shared models); null when the budget"
                        + " has no amount, as instanceBudgetChoice says. Set by organization admins only — a"
                        + " workspace admin can see it but not change it.")
        BigDecimal instanceMonthlyBudgetUsd,

        @Nullable
        @Schema(
                description = "Monthly cap in USD on spend this workspace pays for through its own connected "
                        + "provider; null when the budget has no amount, as ownProviderBudgetChoice says. Set by this "
                        + "workspace's own admins.")
        BigDecimal ownProviderMonthlyBudgetUsd,

        @NonNull @Schema(description = "What the shared-model budget is: a limit, no limit, or no choice yet.")
        LlmBudgetChoice instanceBudgetChoice,

        @NonNull
        @Schema(
                description =
                        "What the budget of the workspace's own provider is: a limit, no limit, or no choice yet.")
        LlmBudgetChoice ownProviderBudgetChoice,

        @NonNull
        @Schema(
                description = "This month's confirmed spend on shared (instance) models, in USD. "
                        + "instanceMonthlyBudgetUsd compares against it plus instanceUnmeasured.upperBoundUsd. A "
                        + "floor, not the full total, while unpricedEventCount is non-zero.")
        BigDecimal instanceTotalCostUsd,

        @NonNull
        @Schema(
                description = "This month's confirmed spend on this workspace's own connected provider(s), in USD. "
                        + "ownProviderMonthlyBudgetUsd compares against it plus ownProviderUnmeasured.upperBoundUsd. "
                        + "Different money from instanceTotalCostUsd: the two are never added together.")
        BigDecimal ownProviderTotalCostUsd,

        @NonNull
        @Schema(
                description = "Shared-model calls this month whose usage was not measured, and the most they can"
                        + " cost. Not part of instanceTotalCostUsd.")
        LlmUnmeasuredUsageDTO instanceUnmeasured,

        @NonNull
        @Schema(
                description = "Own-provider calls this month whose usage was not measured, and the most they can"
                        + " cost. Not part of ownProviderTotalCostUsd.")
        LlmUnmeasuredUsageDTO ownProviderUnmeasured,

        @NonNull
        @Schema(
                description = "Whether this month has an own-provider purse to show. True when the month has at least "
                        + "one own-provider call, priced or not, so a month of confirmed $0.00 calls counts. For the "
                        + "current month, also true when the workspace has an enabled own-provider model on an "
                        + "enabled connection, so its admins can set a provider cap before the first call. The "
                        + "spend and cap fields cannot answer this.")
        Boolean ownProviderInUse,

        @NonNull
        @Schema(
                description =
                        "Runs this month (job attempts and conversation turn attempts, either purse) with at least one "
                                + "call whose cost is unavailable because a rate is missing or the measurement is unverified, "
                                + "and that has no upper bound, each counted once. A capability test with unavailable cost counts once. A practice script call counts toward the "
                                + "run of its review. Those rows are excluded from both totals above, so a non-zero value "
                                + "means the real spend may be higher than shown.")
        Long unpricedEventCount,

        @NonNull
        @Schema(
                description = "Whether host-funded (shared-model) spend is within its cap, has reached it, or cannot "
                        + "be confirmed because shared-model rates are missing or usage measurements are unverified.")
        LlmBudgetVerdict instanceBudgetVerdict,

        @NonNull
        @Schema(description = "The same verdict for spend on this workspace's own provider, against its own cap.")
        LlmBudgetVerdict ownProviderBudgetVerdict,

        @NonNull
        @Schema(
                description = "Whether work on SHARED models is currently paused for this workspace. Authoritative —"
                        + " it mirrors the live gate rather than being derivable from the verdict alone. Always false for"
                        + " a past month, which cannot pause anything.")
        Boolean instancePaused,

        @NonNull @Schema(description = "Whether work on this workspace's OWN provider is currently paused.")
        Boolean ownProviderPaused,

        @NonNull
        @Schema(
                description =
                        "Whether both are paused because of the monthly limit of the organization, which covers all"
                                + " its workspaces. An organization admin can raise it.")
        Boolean organizationLimitReached,

        @NonNull List<LlmUsageByJobTypeDTO> byJobType,
        @NonNull List<LlmUsageByDayDTO> byDay,

        @Nullable
        @Schema(
                description = "Display-only conversion when the instance has a display currency. "
                        + "Absent = show USD only.")
        FxRateInfoDTO fx) {}
