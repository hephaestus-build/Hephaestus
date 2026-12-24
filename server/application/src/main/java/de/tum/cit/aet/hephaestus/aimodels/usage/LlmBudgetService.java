package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Monthly LLM budget cap evaluation over calendar months in UTC.
 *
 * <p>There are two purses, each judged against its own cap and never summed: the host's shared models
 * and the workspace's own provider. A capped purse whose month is UNVERIFIABLE — some event funded from
 * it has neither a confirmed cost nor an upper bound — is blocked exactly like an exhausted one, because a cap you
 * cannot verify is not a cap.
 *
 * <p>The ledger has one row for each model call. A call counts its upper bound from the moment it opens, and its
 * measured cost once it ends; a call whose usage was not measured keeps its bound ({@link
 * LlmUsageEventRepository#SPEND}). So {@link #decide} counts the calls of work that still runs, those at their
 * provider included.
 *
 * <p>A purse that nobody chose, with neither an amount nor a no-limit origin, refuses every paid call ({@link
 * #verdict}, {@link #hold}): a free model's call still runs. The cap verdicts here never see such a purse as capped.
 */
@Service
public class LlmBudgetService implements RunModelBudgets {

    private final LlmUsageEventRepository usageRepository;
    private final WorkspaceQueries workspaceQueries;
    private final ModelCharges modelCharges;

    public LlmBudgetService(
            LlmUsageEventRepository usageRepository, WorkspaceQueries workspaceQueries, ModelCharges modelCharges) {
        this.usageRepository = usageRepository;
        this.workspaceQueries = workspaceQueries;
        this.modelCharges = modelCharges;
    }

    @Transactional(readOnly = true)
    public LlmBudgetDecision decide(Long workspaceId) {
        return loadHeadroom(workspaceId).decide();
    }

    @Override
    @Transactional(readOnly = true)
    public LlmBudgetBlockReason verdict(long workspaceId, @Nullable ModelRoute route) {
        var budgets = workspaceQueries.llmBudgets(workspaceId).orElse(null);
        if (budgets == null) return LlmBudgetBlockReason.NONE;
        // An unchosen purse has no amount, so its cap verdict is NONE and the choice decides alone.
        if (route != null && !chosen(budgets, route.funding()) && !modelCharges.free(route))
            return LlmBudgetBlockReason.NOT_CHOSEN;
        return headroom(budgets).decide().forFunding(route == null ? null : route.funding());
    }

    /** Whether a person or the upgrade chose the purse's budget: an amount, or no limit with its origin. */
    private static boolean chosen(WorkspaceQueries.LlmBudgets budgets, UsageFundingSource purse) {
        return purse == UsageFundingSource.INSTANCE
                ? budgets.instanceBudgetUsd() != null || budgets.instanceUnlimitedOrigin() != null
                : budgets.ownProviderBudgetUsd() != null || budgets.ownProviderUnlimitedOrigin() != null;
    }

    /** The same month-window reads as {@link #decide}, handed back as numbers. */
    @Transactional(readOnly = true)
    public LlmBudgetHeadroom headroom(Long workspaceId) {
        return loadHeadroom(workspaceId);
    }

    /**
     * The headroom that is left once the calls still open have ended: what the measured and the unmeasured calls hold.
     * A call that this refuses waits for the next month or a higher cap; one that only {@link #headroom} refuses waits
     * for the open calls.
     */
    @Transactional(readOnly = true)
    public LlmBudgetHeadroom settledHeadroom(Long workspaceId) {
        LlmBudgetHeadroom headroom = loadHeadroom(workspaceId);
        if (headroom.instanceSpentUsd() == null && headroom.workspaceSpentUsd() == null) return headroom;
        MonthWindow window = MonthWindow.of(YearMonth.now(ZoneOffset.UTC));
        var open = usageRepository.openBounds(workspaceId, window.from(), window.to());
        return headroom.withoutOpenCalls(open.getInstanceUsd(), open.getOwnProviderUsd());
    }

    /**
     * Holds a call's upper bound against the cap of the purse that pays for it, in the transaction that then opens the
     * call's row: the row is the hold. One hold of a workspace runs at a time, from its spend read until its row commits,
     * so two calls can never both fit into the same headroom. A purse without a cap takes no lock, and neither does a
     * purse that nobody chose: it refuses a paid call and lets a free one or a capability probe open.
     *
     * <p>Call it last, after every row lock that the call's path takes, and immediately before the row's insert.
     *
     * @param source the call's source; never a person's own call, which its dispatch grant holds on the personal purse
     * @param purse the funding source of the row that the call opens, so the row counts where it was held
     * @param pricing the pricing of the call's frozen price; only {@code NO_CHARGE} opens on a purse that nobody chose
     * @param boundUsd the most the call can cost; {@code null} when nothing bounds it
     * @throws IllegalStateException when the transaction declares an isolation other than READ COMMITTED
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LlmBudgetHold hold(
            long workspaceId,
            UsageSourceType source,
            UsageFundingSource purse,
            UsagePricingState pricing,
            @Nullable BigDecimal boundUsd) {
        if (source == UsageSourceType.PERSONAL_CONVERSATION)
            throw new IllegalArgumentException("A personal call is held by its dispatch grant, never by a workspace");
        // MANDATORY joins a transaction of any isolation, and the spend read below needs READ COMMITTED. Spring knows
        // only a declared isolation: null is the connection's default, which a pool or database setting can change.
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation != null && isolation != Connection.TRANSACTION_READ_COMMITTED)
            throw new IllegalStateException("A hold reads the spend after its lock, so it needs READ COMMITTED");
        // The caps are read before the lock, so an uncapped purse never waits for it. An administrator edits a cap
        // without this lock, so a read after the lock would not order the edit with the hold either.
        var caps = workspaceQueries.llmBudgets(workspaceId).orElse(null);
        if (caps == null) return LlmBudgetHold.FITS;
        // An admin tests a model before choosing its budget, so a capability probe is the one paid call that opens.
        if (!chosen(caps, purse))
            return pricing == UsagePricingState.NO_CHARGE || source == UsageSourceType.PROBE
                    ? LlmBudgetHold.FITS
                    : LlmBudgetHold.NOT_CHOSEN;
        BigDecimal capUsd =
                purse == UsageFundingSource.INSTANCE ? caps.instanceBudgetUsd() : caps.ownProviderBudgetUsd();
        if (capUsd == null) return LlmBudgetHold.FITS;
        if (boundUsd == null) return LlmBudgetHold.UNBOUNDED;

        usageRepository.lockPurse(workspaceId);
        // The clock after the lock: the transaction's start can lie in the previous month while the lock waited.
        MonthWindow month =
                MonthWindow.of(YearMonth.from(usageRepository.databaseClock().atOffset(ZoneOffset.UTC)));
        // A new statement after the lock. Under READ COMMITTED, the default, each statement reads what committed before
        // it started, so it sees the row of the hold that released the lock. REPEATABLE READ would read the snapshot
        // of the transaction's first statement, before the lock, and two holds would both fit into the same headroom:
        // the guard above refuses it.
        var spend = usageRepository.purseSpend(workspaceId, month.from(), month.to());
        return purse == UsageFundingSource.INSTANCE
                ? judge(
                        spend.getInstanceUsd(),
                        spend.getInstanceOpenUsd(),
                        spend.getInstanceUnknown(),
                        capUsd,
                        boundUsd)
                : judge(
                        spend.getOwnProviderUsd(),
                        spend.getOwnProviderOpenUsd(),
                        spend.getOwnProviderUnknown(),
                        capUsd,
                        boundUsd);
    }

    /** The caller holds the installation row and dates the call by the same clock as this spend read. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fitsInstallation(LlmBudget.Choice choice, LlmUsageRecorder.OpenCall call, Instant at) {
        if (call.price().pricingState() == UsagePricingState.NO_CHARGE) return true;
        var limit = choice.monthlyUsd();
        if (limit == null) return true;
        var bound = call.costBoundUsd();
        if (bound == null) return false;
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation != null && isolation != Connection.TRANSACTION_READ_COMMITTED)
            throw new IllegalStateException("The installation hold needs READ COMMITTED to see the preceding call");
        var month = MonthWindow.of(YearMonth.from(at.atOffset(ZoneOffset.UTC)));
        var spend = usageRepository.installationSpend(month.from(), month.to());
        return judge(spend.getHeldUsd(), spend.getOpenUsd(), spend.getUnknown(), limit, bound) == LlmBudgetHold.FITS;
    }

    /**
     * One capped purse's verdict. EXHAUSTED outranks UNVERIFIABLE: unknown spend can only keep the purse exhausted. A
     * purse that only its open calls hold waits for them, unless its spend is unknown.
     */
    private static LlmBudgetHold judge(
            BigDecimal spentUsd, BigDecimal openUsd, boolean unknown, BigDecimal capUsd, BigDecimal boundUsd) {
        if (refusesBound(spentUsd.subtract(openUsd), capUsd, boundUsd)) return LlmBudgetHold.EXHAUSTED;
        if (unknown) return LlmBudgetHold.UNVERIFIABLE;
        if (refusesBound(spentUsd, capUsd, boundUsd)) return LlmBudgetHold.HELD_BY_OPEN_CALLS;
        return LlmBudgetHold.FITS;
    }

    /** Whether a call of {@code boundUsd} must not open: the cap is reached, or the bound would pass it. */
    private static boolean refusesBound(BigDecimal spentUsd, BigDecimal capUsd, BigDecimal boundUsd) {
        return capReached(spentUsd, capUsd) || spentUsd.add(boundUsd).compareTo(capUsd) > 0;
    }

    /**
     * The instance cap and the measured spend of the month against it ({@link LlmUsageEventRepository#CONFIRMED}),
     * without the upper bound of any open or unmeasured call.
     *
     * @return {@code null} when the instance purse has no cap
     */
    @Transactional(readOnly = true)
    public @Nullable MeasuredSpend measuredInstanceSpend(Long workspaceId) {
        BigDecimal budgetUsd = workspaceQueries
                .llmBudgets(workspaceId)
                .map(WorkspaceQueries.LlmBudgets::instanceBudgetUsd)
                .orElse(null);
        if (budgetUsd == null) return null;
        MonthWindow window = MonthWindow.of(YearMonth.now(ZoneOffset.UTC));
        return new MeasuredSpend(usageRepository.sumConfirmedCost(workspaceId, window.from(), window.to()), budgetUsd);
    }

    /** What a purse's measured calls cost this month, and its cap. */
    public record MeasuredSpend(BigDecimal spentUsd, BigDecimal budgetUsd) {}

    private LlmBudgetHeadroom loadHeadroom(Long workspaceId) {
        return workspaceQueries.llmBudgets(workspaceId).map(this::headroom).orElse(LlmBudgetHeadroom.UNCAPPED);
    }

    private LlmBudgetHeadroom headroom(WorkspaceQueries.LlmBudgets workspace) {
        return headroom(workspace.workspaceId(), workspace.instanceBudgetUsd(), workspace.ownProviderBudgetUsd());
    }

    private LlmBudgetHeadroom headroom(
            Long workspaceId, @Nullable BigDecimal instanceBudgetUsd, @Nullable BigDecimal byoBudgetUsd) {
        MonthWindow window = MonthWindow.of(YearMonth.now(ZoneOffset.UTC));
        BigDecimal instanceSpent = spentIfCapped(
                instanceBudgetUsd, () -> usageRepository.sumCost(workspaceId, window.from(), window.to()));
        BigDecimal byoSpent =
                spentIfCapped(byoBudgetUsd, () -> usageRepository.sumByoCost(workspaceId, window.from(), window.to()));
        return new LlmBudgetHeadroom(
                instanceSpent,
                instanceBudgetUsd,
                probeUnpriced(
                        instanceSpent,
                        instanceBudgetUsd,
                        () -> usageRepository.existsUnpricedInstanceFunded(workspaceId, window.from(), window.to())),
                byoSpent,
                byoBudgetUsd,
                probeUnpriced(
                        byoSpent,
                        byoBudgetUsd,
                        () -> usageRepository.existsUnpricedWorkspaceFunded(workspaceId, window.from(), window.to())));
    }

    /** An uncapped purse is never blocked, so its month-window SUM is never run. */
    private static @Nullable BigDecimal spentIfCapped(@Nullable BigDecimal budgetUsd, Supplier<BigDecimal> pricedCost) {
        return budgetUsd == null ? null : pricedCost.get();
    }

    /**
     * A purse already exhausted on recorded spend alone skips the probe: EXHAUSTED outranks
     * UNVERIFIABLE, and unknown spend can only keep it exhausted.
     */
    private static boolean probeUnpriced(
            @Nullable BigDecimal spentUsd, @Nullable BigDecimal budgetUsd, BooleanSupplier hasUnpriced) {
        if (spentUsd == null || budgetUsd == null || capReached(spentUsd, budgetUsd)) {
            return false;
        }
        return hasUnpriced.getAsBoolean();
    }

    /**
     * The cap comparison, written once so the live gate and the reported verdict can never disagree.
     * Inclusive: a cap of exactly 0 is therefore an immediate pause switch.
     */
    static boolean capReached(BigDecimal confirmedSpendUsd, @Nullable BigDecimal budgetUsd) {
        return budgetUsd != null && confirmedSpendUsd.compareTo(budgetUsd) >= 0;
    }

    /** The verdict for a purse whose spend the caller already has, rather than read here. */
    public static LlmBudgetVerdict verdictFor(
            BigDecimal confirmedSpendUsd, boolean hasUnpricedEvent, @Nullable BigDecimal monthlyBudgetUsd) {
        if (capReached(confirmedSpendUsd, monthlyBudgetUsd)) {
            return LlmBudgetVerdict.EXHAUSTED;
        }
        if (hasUnpricedEvent) {
            return LlmBudgetVerdict.UNVERIFIABLE;
        }
        return LlmBudgetVerdict.WITHIN;
    }

    /** Half-open UTC instant window [from, to) of one calendar month. */
    public record MonthWindow(Instant from, Instant to) {
        public static MonthWindow of(YearMonth month) {
            return new MonthWindow(
                    month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant(),
                    month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        }
    }
}
