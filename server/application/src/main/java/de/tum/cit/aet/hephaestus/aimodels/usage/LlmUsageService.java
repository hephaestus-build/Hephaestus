package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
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
    private final WorkspaceCommands workspaceCommands;
    private final LlmBudgetService llmBudgetService;

    private final ConfigAuditPort configAudit;
    private final AgentRuns runs;

    /** Display-only; no number it produces is ever compared against a budget. */
    private final FxRateLookup fxRateLookup;

    public LlmUsageService(
            LlmUsageEventRepository usageRepository,
            WorkspaceQueries workspaceQueries,
            WorkspaceCommands workspaceCommands,
            LlmBudgetService llmBudgetService,
            ConfigAuditPort configAudit,
            AgentRuns runs,
            FxRateLookup fxRateLookup) {
        this.usageRepository = usageRepository;
        this.workspaceQueries = workspaceQueries;
        this.workspaceCommands = workspaceCommands;
        this.llmBudgetService = llmBudgetService;
        this.configAudit = configAudit;
        this.runs = runs;
        this.fxRateLookup = fxRateLookup;
    }

    @Transactional(readOnly = true)
    public WorkspaceLlmUsageReportDTO getWorkspaceReport(Long workspaceId, YearMonth month) {
        var workspace = workspaceQueries
                .llmBudgets(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));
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

        // One read, so a call that ends meanwhile is either confirmed or bounded, never both. The caps compare
        // confirmed spend plus the bounds; the report shows the bounds apart from the confirmed spend.
        LlmUsageEventRepository.MonthSpend spend =
                usageRepository.aggregateSpend(workspaceId, window.from(), window.to());
        BigDecimal pricedTotal = spend.getInstanceConfirmedUsd();
        BigDecimal ownProviderTotal = spend.getOwnProviderConfirmedUsd();
        BigDecimal instanceCapSpend = pricedTotal.add(spend.getInstanceUpperBoundUsd());
        BigDecimal ownProviderCapSpend = ownProviderTotal.add(spend.getOwnProviderUpperBoundUsd());
        BigDecimal instanceBudget = workspace.instanceBudgetUsd();
        BigDecimal ownProviderBudget = workspace.ownProviderBudgetUsd();
        long unpricedRuns = usageRepository.countUnpricedRuns(workspaceId, window.from(), window.to());
        LlmBudgetVerdict instanceVerdict = LlmBudgetService.verdictFor(
                instanceCapSpend,
                usageRepository.existsUnpricedInstanceFunded(workspaceId, window.from(), window.to()),
                instanceBudget);
        LlmBudgetVerdict ownProviderVerdict = LlmBudgetService.verdictFor(
                ownProviderCapSpend,
                usageRepository.existsUnpricedWorkspaceFunded(workspaceId, window.from(), window.to()),
                ownProviderBudget);
        LlmBudgetDecision decision = livePauseDecision(workspaceId, month);
        boolean ownProviderInUse = ownProviderInUse(
                month,
                usageRepository.isOwnProviderConnected(workspaceId),
                usageRepository.existsWorkspaceFunded(workspaceId, window.from(), window.to()));
        return new WorkspaceLlmUsageReportDTO(
                month.toString(),
                instanceBudget,
                ownProviderBudget,
                LlmBudgetChoice.of(instanceBudget, workspace.instanceUnlimitedOrigin()),
                LlmBudgetChoice.of(ownProviderBudget, workspace.ownProviderUnlimitedOrigin()),
                pricedTotal,
                ownProviderTotal,
                new LlmUnmeasuredUsageDTO(spend.getInstanceCalls(), spend.getInstanceUpperBoundUsd()),
                new LlmUnmeasuredUsageDTO(spend.getOwnProviderCalls(), spend.getOwnProviderUpperBoundUsd()),
                ownProviderInUse,
                unpricedRuns,
                instanceVerdict,
                ownProviderVerdict,
                decision.blocks(UsageFundingSource.INSTANCE),
                decision.blocks(UsageFundingSource.WORKSPACE),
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
        var change = workspaceCommands.updateOwnProviderLlmBudget(workspaceId, monthlyBudgetUsd);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_OWN_PROVIDER_LLM_BUDGET,
                workspaceId,
                workspaceId,
                new OwnProviderLlmBudgetSnapshot(
                        change.previousLimit(),
                        LlmBudgetChoice.of(change.previousLimit(), change.previousUnlimitedOrigin())),
                new OwnProviderLlmBudgetSnapshot(monthlyBudgetUsd, LlmBudgetChoice.chosen(monthlyBudgetUsd))));
        // A raised cap takes effect on the next claim rather than up to an hour later. A run released under a lowered
        // cap is held again at its next claim.
        runs.releaseHolds(workspaceId, AgentRunHold.BUDGET);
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
