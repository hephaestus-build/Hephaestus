package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService.MonthWindow;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A workspace's purse holds each call's upper bound in the call's own row, and one hold of the workspace runs at a time:
 * calls that arrive together cannot pass the cap together. Each call here opens as {@code ProxyCallLedger} opens one,
 * with the hold and then the row in one transaction.
 */
@Tag("integration")
@ResourceLock(value = LlmCatalogTestFixtures.PERSONAL_PURSE, mode = ResourceAccessMode.READ)
class WorkspacePurseHoldIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final LlmPriceSnapshot OWN_PROVIDER = priced(UsageFundingSource.WORKSPACE);
    private static final LlmPriceSnapshot SHARED = priced(UsageFundingSource.INSTANCE);
    private static final BigDecimal DIME = new BigDecimal("0.10");

    @Autowired
    private LlmBudgetService budget;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private LlmUsageEventRepository usage;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final ExecutorService threads = Executors.newCachedThreadPool();

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /**
     * Twenty calls of $0.10 arrive at once at a cap of $1.00. Without the lock, each hold reads the spend before the
     * other calls' rows commit, finds the same headroom and opens: up to all twenty open, and the ledger holds $2.00.
     * The test database's pool lets about ten transactions run at a time, which is enough for that overrun.
     */
    @Test
    void shouldOpenExactlyTheCallsThatTheCapHoldsWhenTheyArriveAtOnce() throws Exception {
        long workspace = workspace("hold-race", null, "1.00");
        int calls = 20;
        var start = new CountDownLatch(1);
        List<Future<Opened>> pending = new ArrayList<>();
        for (int i = 0; i < calls; i++)
            pending.add(threads.submit(() -> {
                await(start);
                return open(workspace, OWN_PROVIDER, DIME);
            }));
        start.countDown();
        List<LlmBudgetHold> verdicts = new ArrayList<>();
        for (var call : pending) verdicts.add(call.get(60, TimeUnit.SECONDS).verdict());

        assertThat(verdicts)
                .filteredOn(verdict -> verdict == LlmBudgetHold.FITS)
                .hasSize(10);
        assertThat(verdicts)
                .as("the refused calls fit once the open ones end")
                .filteredOn(verdict -> verdict == LlmBudgetHold.HELD_BY_OPEN_CALLS)
                .hasSize(10);
        assertThat(openBounds(workspace)).isEqualByComparingTo("1.00");
    }

    /**
     * The interleaving that the race needs, made certain: the first call holds and has not yet written its row. Without
     * the lock, the second hold would read $0 and open too, and the ledger would hold $1.60 under a $1.00 cap.
     */
    @Test
    void shouldMakeASecondHoldWaitUntilTheFirstCallsRowCommits() throws Exception {
        long workspace = workspace("hold-wait", null, "1.00");
        var bound = new BigDecimal("0.80");
        var held = new CountDownLatch(1);
        var insert = new CountDownLatch(1);
        Future<LlmBudgetHold> first = threads.submit(() -> transactions.execute(tx -> {
            var verdict = budget.hold(
                    workspace,
                    UsageSourceType.MENTOR_ATTEMPT,
                    UsageFundingSource.WORKSPACE,
                    UsagePricingState.PRICED,
                    bound);
            held.countDown();
            await(insert);
            recorder.open(call(workspace, OWN_PROVIDER, bound, Instant.now().plusSeconds(600)));
            return verdict;
        }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

        Future<Opened> second = threads.submit(() -> open(workspace, OWN_PROVIDER, bound));
        awaitWaiterOnPurseLock(workspace);
        assertThat(second.isDone()).as("the second hold waits for the first").isFalse();
        insert.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(LlmBudgetHold.FITS);
        assertThat(second.get(10, TimeUnit.SECONDS).verdict()).isEqualTo(LlmBudgetHold.HELD_BY_OPEN_CALLS);
        assertThat(openBounds(workspace)).isEqualByComparingTo("0.80");
    }

    @Test
    void shouldJudgeEachPurseOfAWorkspaceOnlyAgainstItsOwnCap() {
        long workspace = workspace("hold-purses", "1.00", "1.00");

        assertThat(open(workspace, SHARED, new BigDecimal("0.90")).verdict()).isEqualTo(LlmBudgetHold.FITS);
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.90")).verdict())
                .isEqualTo(LlmBudgetHold.FITS);
        assertThat(open(workspace, SHARED, new BigDecimal("0.20")).verdict())
                .isEqualTo(LlmBudgetHold.HELD_BY_OPEN_CALLS);
    }

    /** A measured cost below the bound frees the rest of the bound; a call that never left frees all of it. */
    @Test
    void shouldFreeWhatAMeasuredCallLeavesOfItsBound() {
        long workspace = workspace("hold-settle", null, "1.00");
        UUID first = Objects.requireNonNull(
                open(workspace, OWN_PROVIDER, new BigDecimal("0.80")).call());
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.30")).verdict())
                .isEqualTo(LlmBudgetHold.HELD_BY_OPEN_CALLS);

        // 50,000 input tokens at $2.00 per million cost $0.10.
        transactions.executeWithoutResult(
                tx -> recorder.complete(first, workspace, new LlmUsageRecorder.CallUsage(50_000, 0, 0, 0, 0, 0)));
        assertThat((BigDecimal) row(first).get("cost_usd")).isEqualByComparingTo("0.10");
        var second = open(workspace, OWN_PROVIDER, new BigDecimal("0.30"));
        assertThat(second.verdict()).isEqualTo(LlmBudgetHold.FITS);

        // The proxy ends a call that it refused before the send at zero.
        transactions.executeWithoutResult(tx ->
                recorder.complete(Objects.requireNonNull(second.call()), workspace, LlmUsageRecorder.CallUsage.NONE));
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.90")).verdict())
                .isEqualTo(LlmBudgetHold.FITS);
    }

    /** A replica that stopped during a call leaves its row open; recovery settles it and keeps its bound. */
    @Test
    void shouldKeepTheBoundOfACallThatRecoverySettles() {
        long workspace = workspace("hold-crash", null, "1.00");
        UUID crashed = Objects.requireNonNull(transactions.execute(tx -> recorder.open(call(
                workspace, OWN_PROVIDER, new BigDecimal("0.80"), Instant.now().minusSeconds(1)))));

        recorder.recoverInstanceCalls();

        assertThat(row(crashed)).containsEntry("call_state", "SETTLED");
        assertThat((BigDecimal) row(crashed).get("cost_bound_usd")).isEqualByComparingTo("0.80");
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.30")).verdict())
                .as("no open call frees the bound, so the refusal is final")
                .isEqualTo(LlmBudgetHold.EXHAUSTED);
    }

    @Test
    void shouldRefuseEveryCallOfACappedPurseWhoseMonthHasACallOfUnknownCost() {
        long workspace = workspace("hold-unknown", null, "1.00");
        // A call of an unpriced model without a bound: nobody can say what it cost.
        transactions.executeWithoutResult(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                workspace,
                null,
                null,
                "MODEL_CAPABILITY_PROBE",
                UsageSourceType.PROBE,
                UUID.randomUUID(),
                0,
                null,
                ModelKind.CHAT,
                null,
                "unpriced-model",
                new LlmPriceSnapshot(
                        UsageFundingSource.WORKSPACE, UsagePricingState.UNPRICED, null, null, null, null, null, null),
                null,
                null,
                Instant.now().plusSeconds(600))));

        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.01")).verdict())
                .isEqualTo(LlmBudgetHold.UNVERIFIABLE);
    }

    @Test
    void shouldTakeThePurseLockOnlyForABoundedCallOfACappedPurse() {
        long workspace = workspace("hold-locks", null, "1.00");

        assertThat(holdAndCountLocks(workspace, UsageFundingSource.INSTANCE, DIME))
                .as("the shared purse has no cap")
                .isEqualTo(new Locked(LlmBudgetHold.FITS, 0));
        assertThat(holdAndCountLocks(workspace, UsageFundingSource.WORKSPACE, null))
                .isEqualTo(new Locked(LlmBudgetHold.UNBOUNDED, 0));
        assertThat(holdAndCountLocks(workspace, UsageFundingSource.WORKSPACE, DIME))
                .isEqualTo(new Locked(LlmBudgetHold.FITS, 1));
        assertThat(purseLocks(workspace, true))
                .as("the lock ends with its transaction")
                .isZero();
    }

    /**
     * Nobody chose either budget of a new workspace. A priced call and a call of unknown price wait for the choice and
     * open no row; neither takes the purse lock. A free model's call opens its row.
     */
    @Test
    void shouldRefuseAPaidCallOfAPurseThatNobodyChoseAndOpenAFreeOne() {
        String slug = Unique.slug("hold-not-chosen");
        long workspace = workspaceService
                .createWorkspace(
                        slug,
                        "Hold " + slug,
                        slug + "-org",
                        AccountType.ORG,
                        persistUser(slug + "-owner").getId())
                .getId();

        assertThat(open(workspace, SHARED, DIME).verdict()).isEqualTo(LlmBudgetHold.NOT_CHOSEN);
        assertThat(open(workspace, snapshot(UsageFundingSource.WORKSPACE, UsagePricingState.UNPRICED), DIME)
                        .verdict())
                .isEqualTo(LlmBudgetHold.NOT_CHOSEN);
        assertThat(holdAndCountLocks(workspace, UsageFundingSource.INSTANCE, DIME))
                .isEqualTo(new Locked(LlmBudgetHold.NOT_CHOSEN, 0));
        assertThat(callRows(workspace)).as("a refused call opens no row").isZero();

        var free = open(workspace, snapshot(UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE), DIME);

        assertThat(free.verdict()).isEqualTo(LlmBudgetHold.FITS);
        assertThat(row(Objects.requireNonNull(free.call()))).containsEntry("call_state", "OPEN");
        assertThat(callRows(workspace)).isEqualTo(1);
    }

    /** A person's own call is held by its dispatch grant on the personal purse, never by a workspace's purse. */
    @Test
    void shouldLeaveThePersonalPurseToItsGrant() {
        long workspace = workspace("hold-personal", "1.00", null);
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> budget.hold(
                        workspace,
                        UsageSourceType.PERSONAL_CONVERSATION,
                        UsageFundingSource.INSTANCE,
                        UsagePricingState.PRICED,
                        DIME)))
                .isInstanceOf(IllegalArgumentException.class);

        MonthWindow month = MonthWindow.of(YearMonth.from(usage.databaseClock().atOffset(ZoneOffset.UTC)));
        BigDecimal personal = usage.personalSpend(0L, month.from(), month.to()).getShared();
        assertThat(open(workspace, SHARED, new BigDecimal("0.50")).verdict()).isEqualTo(LlmBudgetHold.FITS);

        assertThat(usage.personalSpend(0L, month.from(), month.to()).getShared())
                .as("a workspace's call never enters the personal purse")
                .isEqualByComparingTo(personal);
    }

    /**
     * A REPEATABLE READ transaction reads the spend from its first statement's snapshot, before the lock, so two holds
     * could share one headroom. The hold refuses it, and a READ COMMITTED call after it holds.
     */
    @Test
    void shouldRefuseAHoldInARepeatableReadTransaction() {
        long workspace = workspace("hold-isolation", null, "1.00");
        var repeatable = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        repeatable.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        assertThatThrownBy(() -> repeatable.executeWithoutResult(tx -> budget.hold(
                        workspace,
                        UsageSourceType.MENTOR_ATTEMPT,
                        UsageFundingSource.WORKSPACE,
                        UsagePricingState.PRICED,
                        DIME)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ COMMITTED");
        assertThat(open(workspace, OWN_PROVIDER, DIME).verdict())
                .as("the default isolation holds")
                .isEqualTo(LlmBudgetHold.FITS);
    }

    private record Opened(LlmBudgetHold verdict, @Nullable UUID call) {}

    /** As {@code ProxyCallLedger} opens a mentor attempt's call: the hold, then the row, in one transaction. */
    private Opened open(long workspace, LlmPriceSnapshot price, BigDecimal bound) {
        return Objects.requireNonNull(transactions.execute(tx -> {
            var verdict = budget.hold(
                    workspace, UsageSourceType.MENTOR_ATTEMPT, price.fundingSource(), price.pricingState(), bound);
            if (verdict != LlmBudgetHold.FITS) return new Opened(verdict, null);
            return new Opened(
                    verdict,
                    recorder.open(call(workspace, price, bound, Instant.now().plusSeconds(600))));
        }));
    }

    private static LlmUsageRecorder.OpenCall call(
            long workspace, LlmPriceSnapshot price, BigDecimal bound, Instant settleAfter) {
        return new LlmUsageRecorder.OpenCall(
                workspace,
                null,
                null,
                UsageSourceType.MENTOR_ATTEMPT.name(),
                UsageSourceType.MENTOR_ATTEMPT,
                UUID.randomUUID(),
                1,
                null,
                ModelKind.CHAT,
                null,
                "held-model",
                price,
                bound,
                null,
                settleAfter);
    }

    private record Locked(LlmBudgetHold verdict, long locks) {}

    private Locked holdAndCountLocks(long workspace, UsageFundingSource purse, @Nullable BigDecimal bound) {
        return Objects.requireNonNull(transactions.execute(tx -> new Locked(
                budget.hold(workspace, UsageSourceType.MENTOR_ATTEMPT, purse, UsagePricingState.PRICED, bound),
                purseLocks(workspace, true))));
    }

    /** The workspace's purse lock in {@code pg_locks}: a bigint advisory key is split into two 32-bit halves. */
    private long purseLocks(long workspace, boolean granted) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM pg_locks l"
                        + " CROSS JOIN hashtextextended('llm-purse:' || CAST(? AS text), 0) AS h(k)"
                        + " WHERE l.locktype = 'advisory' AND l.granted = ? AND l.objsubid = 1"
                        + " AND l.classid = ((h.k >> 32) & 4294967295)::oid AND l.objid = (h.k & 4294967295)::oid",
                Long.class,
                workspace,
                granted));
    }

    private void awaitWaiterOnPurseLock(long workspace) throws InterruptedException {
        Instant until = Instant.now().plusSeconds(10);
        while (purseLocks(workspace, false) == 0) {
            assertThat(Instant.now()).as("a hold waits for the purse lock").isBefore(until);
            Thread.sleep(20); // NOPMD - polls the database for a lock waiter
        }
    }

    private BigDecimal openBounds(long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COALESCE(SUM(cost_bound_usd), 0) FROM llm_usage_event"
                        + " WHERE workspace_id = ? AND call_state = 'OPEN'",
                BigDecimal.class,
                workspace));
    }

    private Map<String, @Nullable Object> row(UUID call) {
        return jdbc.queryForMap("SELECT call_state, cost_usd, cost_bound_usd FROM llm_usage_event WHERE id = ?", call);
    }

    private long workspace(String slug, @Nullable String instanceCap, @Nullable String ownProviderCap) {
        long id = createWorkspace(slug, "Hold " + slug, slug + "-org", AccountType.ORG, persistUser(slug + "-owner"))
                .getId();
        jdbc.update(
                "UPDATE workspace SET monthly_llm_budget_usd = ?, monthly_byo_llm_budget_usd = ? WHERE id = ?",
                instanceCap == null ? null : new BigDecimal(instanceCap),
                ownProviderCap == null ? null : new BigDecimal(ownProviderCap),
                id);
        return id;
    }

    private long callRows(long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM llm_usage_event WHERE workspace_id = ?", Long.class, workspace));
    }

    private static LlmPriceSnapshot priced(UsageFundingSource purse) {
        return snapshot(purse, UsagePricingState.PRICED);
    }

    /** A priced snapshot has rates; a free one and one of unknown price have none. */
    private static LlmPriceSnapshot snapshot(UsageFundingSource purse, UsagePricingState pricing) {
        boolean priced = pricing == UsagePricingState.PRICED;
        return new LlmPriceSnapshot(
                purse,
                pricing,
                null,
                null,
                priced ? new BigDecimal("2.00") : null,
                priced ? new BigDecimal("8.00") : null,
                null,
                null);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The latch never opened");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
