package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelScope;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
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
    private final AgentRuns runs;

    /** Display-only; no number it produces is ever compared against a budget. */
    private final FxRateLookup fxRateLookup;

    @Transactional(readOnly = true)
    public List<RecentModelUsageDTO> recentModels(long workspaceId, Instant until) {
        return usageRepository
                .recentModels(workspaceId, until.truncatedTo(ChronoUnit.DAYS).minus(Duration.ofDays(6)), until)
                .stream()
                .map(row -> new RecentModelUsageDTO(
                        LlmModelScope.valueOf(row.getScope()),
                        row.getModelId(),
                        row.getModel(),
                        row.getDay(),
                        row.getOperation(),
                        row.getInputTokens(),
                        row.getOutputTokens(),
                        row.getCacheReadTokens(),
                        row.getCacheWriteTokens(),
                        row.getTimedCalls(),
                        row.getCalls(),
                        row.getFailures(),
                        row.getMeanSeconds(),
                        row.getCostUsd(),
                        row.getIncompleteCost()))
                .toList();
    }

    public LlmUsageService(
            LlmUsageEventRepository usageRepository,
            WorkspaceQueries workspaceQueries,
            WorkspaceBudgets workspaceBudgets,
            LlmBudgetService llmBudgetService,
            AuditLog configAudit,
            AgentRuns runs,
            FxRateLookup fxRateLookup) {
        this.usageRepository = usageRepository;
        this.workspaceQueries = workspaceQueries;
        this.workspaceBudgets = workspaceBudgets;
        this.llmBudgetService = llmBudgetService;
        this.configAudit = configAudit;
        this.runs = runs;
        this.fxRateLookup = fxRateLookup;
    }

    @Transactional(readOnly = true)
    public PeriodUsageDTO period(
            long workspaceId, TimeRange range, boolean partialHistory, boolean hourly, boolean details) {
        var models =
                usageRepository
                        .periodModels(workspaceId, range.from(), range.to(), hourly ? "hour" : "day", details)
                        .stream()
                        .map(row -> new PeriodUsageDTO.Model(
                                row.getDay(),
                                row.getOperation(),
                                row.getFunding(),
                                row.getModel(),
                                row.getPractice(),
                                row.getItemKind(),
                                row.getReviewId(),
                                row.getFailedUsd(),
                                row.getCancelledUsd(),
                                row.getConfirmedUsd(),
                                row.getUnmeasured(),
                                row.getInputTokens(),
                                row.getOutputTokens(),
                                row.getCacheReadTokens(),
                                row.getCacheWriteTokens(),
                                row.getReasoningTokens()))
                        .toList();
        var totals = models.stream()
                .collect(Collectors.groupingBy(PeriodUsageDTO.Model::funding, TreeMap::new, Collectors.toList()))
                .entrySet()
                .stream()
                .map(payer -> new PeriodUsageDTO.Total(
                        payer.getKey(),
                        payer.getValue().stream()
                                .map(PeriodUsageDTO.Model::confirmedUsd)
                                .reduce(BigDecimal.ZERO, BigDecimal::add),
                        payer.getValue().stream()
                                .mapToLong(PeriodUsageDTO.Model::unmeasured)
                                .sum()))
                .toList();
        return new PeriodUsageDTO(range.from(), range.to(), partialHistory, totals, models);
    }

    @Transactional(readOnly = true)
    public WorkspaceLlmUsageReportDTO getWorkspaceReport(Long workspaceId, YearMonth month) {
        if (workspaceQueries.findById(workspaceId).isEmpty()) {
            throw new EntityNotFoundException("Workspace", workspaceId.toString());
        }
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
                                row.getReasoningTokens(),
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
