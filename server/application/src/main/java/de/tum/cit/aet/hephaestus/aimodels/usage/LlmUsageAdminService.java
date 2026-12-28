package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdminLlmUsageReportDTO.InstallationBudgetChoice;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdminLlmUsageReportDTO.InstallationUsageDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateInfoDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Instance-admin side of LLM cost governance: the cross-tenant month rollup (spend totals only —
 * metadata, no tenant content) and the per-workspace budget cap write.
 *
 * <p>The {@link WorkspaceAgnostic} bypass is declared on {@link #getReport} alone, not on the class:
 * {@link #updateBudget} writes exactly one workspace's row, so it stays inside the tenancy inspector
 * where a stray cross-tenant write is still an error.
 */
@Service
public class LlmUsageAdminService {

    private final LlmUsageEventRepository usageRepository;
    private final LlmBudgetRepository budgetRepository;
    private final WorkspaceBudgets workspaceBudgets;
    private final AuditLog configAudit;
    private final AgentRuns runs;

    /** Display-only; never an input to a cap comparison. */
    private final FxRateLookup fxRateLookup;

    public LlmUsageAdminService(
            LlmUsageEventRepository usageRepository,
            LlmBudgetRepository budgetRepository,
            WorkspaceBudgets workspaceBudgets,
            AuditLog configAudit,
            AgentRuns runs,
            FxRateLookup fxRateLookup) {
        this.usageRepository = usageRepository;
        this.budgetRepository = budgetRepository;
        this.workspaceBudgets = workspaceBudgets;
        this.configAudit = configAudit;
        this.runs = runs;
        this.fxRateLookup = fxRateLookup;
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Instance-admin spend rollup aggregates across all tenants (spend metadata only)")
    public AdminLlmUsageReportDTO getReport(YearMonth month) {
        LlmBudgetService.MonthWindow window = LlmBudgetService.MonthWindow.of(month);
        boolean isCurrentMonth = LlmUsageService.isCurrentMonth(month);
        FxRateInfoDTO fx = fxRateLookup.forMonth(month).orElse(null);
        List<AdminWorkspaceLlmUsageDTO> workspaces =
                usageRepository.aggregateByWorkspace(window.from(), window.to()).stream()
                        .map(row -> toRollup(row, month, isCurrentMonth))
                        .toList();
        var budget =
                budgetRepository.installationBalance(window.from()).orElse(LlmBudget.Balance.empty("INSTALLATION"));
        var history = isCurrentMonth ? null : usageRepository.installationSpend(window.from(), window.to());
        var installation = new InstallationUsageDTO(
                budget.monthlyUsd(),
                budget.origin() == null
                        ? InstallationBudgetChoice.NOT_CHOSEN
                        : InstallationBudgetChoice.valueOf(budget.origin()),
                history == null ? budget.confirmedUsd() : history.getConfirmedUsd(),
                history == null
                        ? new LlmUnmeasuredUsageDTO(budget.unmeasuredCalls(), budget.upperBoundUsd())
                        : new LlmUnmeasuredUsageDTO(history.getUnmeasuredCalls(), history.getUpperBoundUsd()),
                history == null ? budget.unknown() : history.getUnknown(),
                isCurrentMonth ? window.to() : null);
        return new AdminLlmUsageReportDTO(month.toString(), fx, workspaces, installation);
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("An instance admin reads spend for one team workspace by id")
    public Optional<AdminWorkspaceLlmUsageDTO> getWorkspaceUsage(long workspaceId, YearMonth month) {
        var window = LlmBudgetService.MonthWindow.of(month);
        return usageRepository.aggregateByWorkspace(window.from(), window.to(), workspaceId).stream()
                .findFirst()
                .map(row -> toRollup(row, month, LlmUsageService.isCurrentMonth(month)));
    }

    /**
     * The service resolves the team workspace before it checks the choice.
     * A hidden or missing workspace must return 404 even when the request has no choice.
     */
    @Transactional
    public void updateBudget(String workspaceSlug, UpdateLlmBudgetRequestDTO request) {
        var change = workspaceBudgets.chooseShared(workspaceSlug, request::chosenAmountUsd);
        var amountUsd = request.monthlyBudgetUsd();
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_INSTANCE_LLM_BUDGET,
                change.workspaceId(),
                change.workspaceId(),
                new LlmBudgetSnapshot(
                        change.previousLimit(),
                        LlmBudgetChoice.of(change.previousLimit(), change.previousUnlimitedOrigin())),
                new LlmBudgetSnapshot(amountUsd, LlmBudgetChoice.chosen(amountUsd))));
        // A raised cap takes effect on the next claim rather than up to an hour later. A run released under a lowered
        // cap is held again at its next claim.
        runs.releaseHolds(change.workspaceId(), AgentRunHold.BUDGET);
    }

    private static AdminWorkspaceLlmUsageDTO toRollup(
            LlmUsageEventRepository.WorkspaceAggregate row, YearMonth month, boolean isCurrentMonth) {
        LlmBudgetVerdict instanceVerdict = LlmBudgetService.verdictFor(
                row.getPricedTotalCostUsd().add(row.getInstanceUpperBoundUsd()),
                row.isHasUnpricedInstanceUsage(),
                row.getMonthlyBudgetUsd());
        LlmBudgetVerdict ownProviderVerdict = LlmBudgetService.verdictFor(
                row.getByoTotalCostUsd().add(row.getOwnProviderUpperBoundUsd()),
                row.isHasUnpricedByoUsage(),
                row.getByoMonthlyBudgetUsd());
        return new AdminWorkspaceLlmUsageDTO(
                row.getWorkspaceSlug(),
                row.getDisplayName(),
                row.getMonthlyBudgetUsd(),
                row.getByoMonthlyBudgetUsd(),
                LlmBudgetChoice.of(row.getMonthlyBudgetUsd(), origin(row.getInstanceUnlimitedOrigin())),
                LlmBudgetChoice.of(row.getByoMonthlyBudgetUsd(), origin(row.getOwnProviderUnlimitedOrigin())),
                row.getPricedTotalCostUsd(),
                row.getByoTotalCostUsd(),
                new LlmUnmeasuredUsageDTO(row.getInstanceUnmeasuredCalls(), row.getInstanceUpperBoundUsd()),
                new LlmUnmeasuredUsageDTO(row.getOwnProviderUnmeasuredCalls(), row.getOwnProviderUpperBoundUsd()),
                LlmUsageService.ownProviderInUse(month, row.isOwnProviderConnected(), row.isHasByoUsage()),
                row.getEvents(),
                instanceVerdict,
                ownProviderVerdict,
                isCurrentMonth && instanceVerdict != LlmBudgetVerdict.WITHIN,
                isCurrentMonth && ownProviderVerdict != LlmBudgetVerdict.WITHIN);
    }

    private static @Nullable LlmBudgetOrigin origin(@Nullable String stored) {
        return stored == null ? null : LlmBudgetOrigin.valueOf(stored);
    }

    /** The amount, or {@code null} when the choice has none. */
    public record LlmBudgetSnapshot(@Nullable BigDecimal monthlyLlmBudgetUsd, LlmBudgetChoice choice)
            implements ConfigAuditSnapshot {}
}
