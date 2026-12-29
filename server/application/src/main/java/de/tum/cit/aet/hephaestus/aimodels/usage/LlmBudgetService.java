package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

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

    private final LlmBudgetRepository totals;
    private final WorkspaceBudgets budgets;
    private final ModelCharges modelCharges;

    public LlmBudgetService(LlmBudgetRepository totals, WorkspaceBudgets budgets, ModelCharges modelCharges) {
        this.totals = totals;
        this.budgets = budgets;
        this.modelCharges = modelCharges;
    }

    @Transactional(readOnly = true)
    public LlmBudgetDecision decide(Long workspaceId) {
        return loadHeadroom(workspaceId).decide();
    }

    @Override
    @Transactional(readOnly = true)
    public LlmBudgetBlockReason verdict(long workspaceId, @Nullable ModelRoute route) {
        var pair = budgets.read(workspaceId);
        if (route != null && !pair.forSource(route.funding()).chosen() && !modelCharges.free(route))
            return LlmBudgetBlockReason.NOT_CHOSEN;
        return headroom(pair).decide().forFunding(route == null ? null : route.funding());
    }

    @Override
    @Transactional(readOnly = true)
    public @Nullable Long planningTokens(long workspaceId, JsonNode model) {
        var price = LlmPriceJson.read(model.path("model").get("priceSnapshot")).orElse(null);
        if (price == null) return null;
        var rate = Stream.of(
                        price.per1mInputUsd(),
                        price.per1mOutputUsd(),
                        price.per1mCacheReadUsd(),
                        price.per1mCacheWriteUsd())
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::max);
        if (rate.signum() == 0) return null;
        var balance = budgets.read(workspaceId).forSource(price.fundingSource());
        var cap = balance.monthlyUsd();
        if (cap == null) return null;
        var available = cap.subtract(balance.spent()).max(BigDecimal.ZERO);
        return available
                .movePointRight(6)
                .divide(rate, 0, RoundingMode.DOWN)
                .min(BigDecimal.valueOf(9_007_199_254_740_991L))
                .longValueExact();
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
        var pair = budgets.read(workspaceId);
        return headroom(pair)
                .withoutOpenCalls(pair.instance().openUsd(), pair.own().openUsd());
    }

    /**
     * Holds a call's upper bound against the cap of the purse that pays for it, in the transaction that then opens the
     * call's row. The lock on that budget orders the hold with other calls and changes to the limit.
     * A budget without a choice admits only free calls and capability probes.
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
        var balance = budgets.lock(workspaceId, purse);
        if (!balance.chosen())
            return pricing == UsagePricingState.NO_CHARGE || source == UsageSourceType.PROBE
                    ? LlmBudgetHold.FITS
                    : LlmBudgetHold.NOT_CHOSEN;
        var limit = balance.monthlyUsd();
        if (limit == null) return LlmBudgetHold.FITS;
        if (boundUsd == null) return LlmBudgetHold.UNBOUNDED;
        return judge(balance.spent(), balance.openUsd(), balance.unknown(), limit, boundUsd);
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
        var spend = totals.installationBalance(at).orElseThrow();
        return judge(spend.spent(), spend.openUsd(), spend.unknown(), limit, bound) == LlmBudgetHold.FITS;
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
        var row = budgets.read(workspaceId).instance();
        var limit = row.monthlyUsd();
        return limit == null ? null : new MeasuredSpend(row.confirmedUsd(), limit);
    }

    @Transactional(readOnly = true)
    public @Nullable MeasuredSpend measuredWorkspaceSpend(long workspaceId) {
        var row = budgets.read(workspaceId).own();
        var limit = row.monthlyUsd();
        return limit == null ? null : new MeasuredSpend(row.confirmedUsd(), limit);
    }

    /** What a purse's measured calls cost this month, and its cap. */
    public record MeasuredSpend(BigDecimal spentUsd, BigDecimal budgetUsd) {}

    private LlmBudgetHeadroom loadHeadroom(long workspaceId) {
        return headroom(budgets.read(workspaceId));
    }

    private static LlmBudgetHeadroom headroom(WorkspaceBudgets.Pair pair) {
        var instance = pair.instance();
        var own = pair.own();
        return new LlmBudgetHeadroom(
                instance.monthlyUsd() == null ? null : instance.spent(),
                instance.monthlyUsd(),
                instance.monthlyUsd() != null && instance.unknown(),
                own.monthlyUsd() == null ? null : own.spent(),
                own.monthlyUsd(),
                own.monthlyUsd() != null && own.unknown());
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
