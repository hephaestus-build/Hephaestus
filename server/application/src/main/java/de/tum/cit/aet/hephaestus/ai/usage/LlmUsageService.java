package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetVerdict;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspace-scoped side of the LLM usage ledger: the month rollup a workspace admin sees, and its own
 * cap. The cross-tenant rollup and the host's cap live on {@link LlmUsageAdminService}.
 */
@Service
public class LlmUsageService {

    private final LlmUsageEventRepository usageRepository;
    private final WorkspaceQueries workspaceQueries;
    private final WorkspaceBudgets workspaceBudgets;
    private final LlmBudgetService llmBudgetService;

    private final AuditLog configAudit;

    /** Display-only; no number it produces is ever compared against a budget. */
    private final FxRateLookup fxRateLookup;

    public LlmUsageService(
            LlmUsageEventRepository usageRepository,
            WorkspaceQueries workspaceQueries,
            WorkspaceBudgets workspaceBudgets,
            LlmBudgetService llmBudgetService,
            AuditLog configAudit,
            FxRateLookup fxRateLookup) {
        this.usageRepository = usageRepository;
        this.workspaceQueries = workspaceQueries;
        this.workspaceBudgets = workspaceBudgets;
        this.llmBudgetService = llmBudgetService;
        this.configAudit = configAudit;
        this.fxRateLookup = fxRateLookup;
    }

    /** For an admin of the organization. Row security hides the workspaces of every other organization. */
    @Transactional(readOnly = true)
    public WorkspaceLlmUsageReportDTO getWorkspaceReport(String slug, YearMonth month) {
        long workspaceId =
                usageRepository.findTeamId(slug).orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
        return report(workspaceId, month);
    }

    @Transactional(readOnly = true)
    public WorkspaceLlmUsageReportDTO getWorkspaceReport(Long workspaceId, YearMonth month) {
        if (workspaceQueries.findById(workspaceId).isEmpty()) {
            throw new EntityNotFoundException("Workspace", workspaceId.toString());
        }
        return report(workspaceId, month);
    }

    private WorkspaceLlmUsageReportDTO report(long workspaceId, YearMonth month) {
        var workspace = workspaceBudgets.read(workspaceId);
        LlmBudgetService.MonthWindow window = LlmBudgetService.MonthWindow.of(month);

        List<LlmUsageByJobTypeDTO> byJobType =
                usageRepository.aggregateByJobType(workspaceId, window.from(), window.to()).stream()
                        .map(row -> new LlmUsageByJobTypeDTO(
                                row.getJobType(),
                                row.getPricedTotalCostUsd(),
                                row.getByoTotalCostUsd(),
                                row.getUnpricedEventCount(),
                                row.getInputTokens(),
                                row.getOutputTokens(),
                                row.getCacheReadTokens(),
                                row.getCacheWriteTokens(),
                                row.getTotalCalls(),
                                row.getEvents()))
                        .toList();

        List<LlmUsageByDayDTO> byDay = usageRepository.aggregateByDay(workspaceId, window.from(), window.to()).stream()
                .map(row -> new LlmUsageByDayDTO(
                        row.getDay(),
                        row.getPricedTotalCostUsd(),
                        row.getByoTotalCostUsd(),
                        row.getUnpricedEventCount(),
                        row.getEvents()))
                .toList();

        var current = isCurrentMonth(month);
        var history = current ? null : usageRepository.aggregateSpend(workspaceId, window.from(), window.to());
        var shared = workspace.instance();
        var own = workspace.own();
        BigDecimal pricedTotal = history == null ? shared.confirmedUsd() : history.getInstanceConfirmedUsd();
        BigDecimal ownProviderTotal = history == null ? own.confirmedUsd() : history.getOwnProviderConfirmedUsd();
        var sharedBound = history == null ? shared.upperBoundUsd() : history.getInstanceUpperBoundUsd();
        var ownBound = history == null ? own.upperBoundUsd() : history.getOwnProviderUpperBoundUsd();
        BigDecimal instanceCapSpend = pricedTotal.add(sharedBound);
        BigDecimal ownProviderCapSpend = ownProviderTotal.add(ownBound);
        BigDecimal instanceBudget = shared.monthlyUsd();
        BigDecimal ownProviderBudget = own.monthlyUsd();
        long unpricedRuns = usageRepository.countUnpricedRuns(workspaceId, window.from(), window.to());
        LlmBudgetVerdict instanceVerdict = LlmBudgetService.verdictFor(
                instanceCapSpend,
                current
                        ? shared.unknown()
                        : usageRepository.existsUnpricedInstanceFunded(workspaceId, window.from(), window.to()),
                instanceBudget);
        LlmBudgetVerdict ownProviderVerdict = LlmBudgetService.verdictFor(
                ownProviderCapSpend,
                current
                        ? own.unknown()
                        : usageRepository.existsUnpricedWorkspaceFunded(workspaceId, window.from(), window.to()),
                ownProviderBudget);
        LlmBudgetDecision decision = livePauseDecision(workspaceId, month);
        boolean ownProviderInUse = ownProviderInUse(
                month,
                usageRepository.isOwnProviderConnected(workspaceId),
                (current && (own.spent().signum() > 0 || own.unknown() || own.unmeasuredCalls() > 0))
                        || usageRepository.existsWorkspaceFunded(workspaceId, window.from(), window.to()));
        return new WorkspaceLlmUsageReportDTO(
                month.toString(),
                instanceBudget,
                ownProviderBudget,
                LlmBudgetChoice.of(instanceBudget, shared.unlimitedOrigin()),
                LlmBudgetChoice.of(ownProviderBudget, own.unlimitedOrigin()),
                pricedTotal,
                ownProviderTotal,
                new LlmUnmeasuredUsageDTO(
                        history == null ? shared.unmeasuredCalls() : history.getInstanceCalls(), sharedBound),
                new LlmUnmeasuredUsageDTO(
                        history == null ? own.unmeasuredCalls() : history.getOwnProviderCalls(), ownBound),
                ownProviderInUse,
                unpricedRuns,
                instanceVerdict,
                ownProviderVerdict,
                decision.blocks(UsageFundingSource.INSTANCE),
                decision.blocks(UsageFundingSource.WORKSPACE),
                decision.instanceFunded() == LlmBudgetBlockReason.ORGANIZATION_LIMIT,
                byJobType,
                byDay,
                fxRateLookup.forMonth(month).orElse(null));
    }

    /**
     * The mirror of {@code LlmUsageAdminService#updateBudget} for the purse the workspace itself pays:
     * same instrument, same audit trail, and it cannot reach the host's cap. A null amount is no limit.
     */
    @Transactional
    public void updateOwnProviderBudget(Long workspaceId, @Nullable BigDecimal monthlyBudgetUsd) {
        var change = workspaceBudgets.chooseOwn(workspaceId, monthlyBudgetUsd);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_OWN_PROVIDER_LLM_BUDGET,
                workspaceId,
                workspaceId,
                new OwnProviderLlmBudgetSnapshot(
                        change.previousLimit(),
                        LlmBudgetChoice.of(change.previousLimit(), change.previousUnlimitedOrigin())),
                new OwnProviderLlmBudgetSnapshot(monthlyBudgetUsd, LlmBudgetChoice.chosen(monthlyBudgetUsd))));
    }

    /**
     * Whether a month's report shows the workspace's own-provider purse. The ledger answers for every
     * month: one own-provider row, priced or not, is use. For the current month, an own-provider model
     * that work can run on also counts, so its admins can cap that purse before the first run. A
     * connection has no history, so it says nothing about a past month.
     */
    static boolean ownProviderInUse(YearMonth month, boolean ownProviderConnected, boolean hasOwnProviderUsage) {
        return hasOwnProviderUsage || (ownProviderConnected && isCurrentMonth(month));
    }

    static boolean isCurrentMonth(YearMonth month) {
        return month.equals(YearMonth.now(ZoneOffset.UTC));
    }

    /** The live gate's verdict, which always evaluates against now — so a closed month pauses nothing. */
    private LlmBudgetDecision livePauseDecision(Long workspaceId, YearMonth month) {
        return isCurrentMonth(month) ? llmBudgetService.decide(workspaceId) : LlmBudgetDecision.ALLOWED;
    }

    /** The amount, or {@code null} when the choice has none. */
    public record OwnProviderLlmBudgetSnapshot(@Nullable BigDecimal monthlyBudgetUsd, LlmBudgetChoice choice)
            implements ConfigAuditSnapshot {}
}
