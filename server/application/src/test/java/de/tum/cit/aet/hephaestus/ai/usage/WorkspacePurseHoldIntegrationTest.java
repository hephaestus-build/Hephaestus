package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService.MonthWindow;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPool;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** A hold checks the paying budget under its row lock and opens the call in the same transaction. */
@Tag("integration")
class WorkspacePurseHoldIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final LlmPriceSnapshot OWN_PROVIDER = priced(UsageFundingSource.WORKSPACE);
    private static final LlmPriceSnapshot SHARED = priced(UsageFundingSource.INSTANCE);
    private static final BigDecimal DIME = new BigDecimal("0.10");

    @Autowired
    private LlmBudgetService budget;

    @Autowired
    private WorkspaceBudgets budgets;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private ActorPlaces places;

    @Autowired
    private LedgerPlaces ledgerPlaces;

    @Autowired
    private LlmUsageEventRepository usage;

    @Autowired
    private LlmCallPoolRepository pools;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final ExecutorService threads = Executors.newCachedThreadPool();

    @Test
    void shouldRotateWorkspacesAndRunsEvenWhenAWideReviewRetriesFirst() {
        long first = workspace("turn-first", null, null);
        long second = workspace("turn-second", null, null);
        UUID wide = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            long pool = onePlacePool();
            pools.waitForTurn(pool, first, wide);
            pools.waitForTurn(pool, first, wide);
            pools.waitForTurn(pool, first, next);
            pools.waitForTurn(pool, first, wide);
            assertThat(capacity(pool, first, wide).getTurn()).isTrue();
            jdbc.update(
                    "UPDATE llm_call_permit SET renewed_at=now()-interval '10 seconds' WHERE pool_id=? AND source_id=?",
                    pool,
                    wide);
            pools.waitForTurn(pool, first, wide);
            assertThat(capacity(pool, first, next).getTurn()).isTrue();
            pools.leaveQueue(pool, first, next);
            pools.waitForTurn(pool, first, next);
            pools.waitForTurn(pool, second, other);
            assertThat(capacity(pool, first, wide).getTurn()).isTrue();
            pools.leaveQueue(pool, first, wide);
            grant(pool, first, wide);
            pools.waitForTurn(pool, first, wide);
            assertThat(capacity(pool, first, wide).getTurn()).isFalse();
            var capacity = capacity(pool, second, other);
            assertThat(capacity.getBusy()).isOne();
            assertThat(capacity.getTurn()).isTrue();
            places.inOwnWorkspaces(
                    List.of(first),
                    bound -> jdbc.update(
                            "UPDATE llm_usage_event SET call_state='ENDED' WHERE workspace_id=? AND runtime_pool_id=?",
                            bound,
                            pool));
            assertThat(capacity(pool, first, wide).getTurn()).isFalse();
            assertThat(capacity(pool, first, next).getTurn()).isFalse();
            pools.leaveQueue(pool, first, next);
            pools.leaveQueue(pool, second, other);
            grant(pool, second, other);
            assertThat(capacity(pool, first, wide).getTurn()).isTrue();
            assertThat(capacity(pool, first, next).getTurn()).isTrue();
            pools.waitForTurn(pool, first, next);
            assertThat(capacity(pool, first, wide).getTurn()).isFalse();
            pools.leaveQueue(null, first, next);
            assertThat(capacity(pool, first, wide).getTurn()).isTrue();
            pools.waitForTurn(pool, first, next);
            jdbc.update("UPDATE llm_call_permit SET renewed_at=now()-interval '10 seconds' WHERE pool_id=?", pool);
            assertThat(capacity(pool, first, wide).getTurn()).isTrue();
            pools.expireWaiters();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM llm_call_permit WHERE pool_id=?", Long.class, pool))
                    .isZero();
            places.inOwnWorkspaces(
                    List.of(first, second),
                    bound -> jdbc.update(
                            "UPDATE llm_usage_event SET occurred_at=now()-interval '29 minutes',"
                                    + " dispatched_at=now()-interval '29 minutes'"
                                    + " WHERE workspace_id=? AND runtime_pool_id=?",
                            bound,
                            pool));
            assertThat(capacity(pool, first, wide).getBusy()).isZero();
            places.inOwnWorkspaces(
                    List.of(second), bound -> assertThat(openBounds(bound)).isEqualByComparingTo(DIME));
        });
    }

    @Test
    void shouldReleaseOnlyTheStoppedRunsPlacesAcrossPoolsWithoutReleasingItsOpenCharge() {
        long workspace = workspace("stopped-run", null, null);
        long other = workspace("still-waiting", null, null);
        UUID stopped = UUID.randomUUID();
        UUID waiting = UUID.randomUUID();
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            long first = onePlacePool();
            long second = onePlacePool();
            grant(first, workspace, stopped);
            for (long pool : List.of(first, second)) {
                pools.waitForTurn(pool, workspace, stopped);
                pools.waitForTurn(pool, workspace, stopped);
                pools.waitForTurn(pool, workspace, waiting);
                pools.waitForTurn(pool, other, stopped);
                assertThat(waiters(pool, workspace)).containsExactlyInAnyOrder(stopped, waiting);
            }

            pools.leaveQueue(null, workspace, stopped);
            for (long pool : List.of(first, second)) {
                assertThat(waiters(pool, workspace)).containsExactly(waiting);
                assertThat(waiters(pool, other)).containsExactly(stopped);
            }
            places.inOwnWorkspaces(
                    List.of(workspace), bound -> assertThat(openBounds(bound)).isEqualByComparingTo(DIME));
        });
    }

    private List<UUID> waiters(long pool, long workspace) {
        return jdbc
                .queryForList(
                        "SELECT source_id FROM llm_call_permit WHERE pool_id=? AND workspace_id=?",
                        UUID.class,
                        pool,
                        workspace)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private long onePlacePool() {
        var modelPool = new LlmCallPool();
        modelPool.setSlug("turn-" + UUID.randomUUID());
        modelPool.setDisplayName("Shared");
        modelPool.setMaxConcurrentCalls(1);
        long pool = pools.saveAndFlush(modelPool).getId();
        assertThat(pools.lockAdmission(pool)).isPresent();
        return pool;
    }

    /** One transaction plays several workspaces here, so each step binds its own. */
    private LlmUsageEventRepository.Capacity capacity(long pool, long workspace, UUID run) {
        var read = new AtomicReference<LlmUsageEventRepository.Capacity>();
        places.inOwnWorkspaces(List.of(workspace), bound -> read.set(usage.runtimeCapacity(pool, bound, run)));
        return read.get();
    }

    private void grant(long pool, long workspace, UUID run) {
        places.inOwnWorkspaces(List.of(workspace), bound -> jdbc.update("""
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,
                    model_kind,call_state,cost_bound_usd,started_at,occurred_at,runtime_pool_id,
                    runtime_expires_at,runtime_call,dispatched_at)
                VALUES(gen_random_uuid(),?,'RUNTIME_SESSION','CONVERSATION_TURN',?,1,'CHAT','OPEN',?,
                    clock_timestamp(),clock_timestamp(),?,clock_timestamp()+interval '1 minute','call',clock_timestamp())
                """, bound, run, DIME, pool));
    }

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
            pending.add(threads.submit(OrganizationJobs.captureCall(() -> {
                await(start);
                return open(workspace, OWN_PROVIDER, DIME);
            })));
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
        var holder = new AtomicInteger();
        Future<LlmBudgetHold> first =
                threads.submit(OrganizationJobs.captureCall(() -> LedgerCaller.in(workspace, transactions, () -> {
                    holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    var verdict = budget.hold(
                            workspace,
                            UsageSourceType.MENTOR_ATTEMPT,
                            UsageFundingSource.WORKSPACE,
                            UsagePricingState.PRICED,
                            bound);
                    held.countDown();
                    await(insert);
                    recorder.open(
                            call(workspace, OWN_PROVIDER, bound, Instant.now().plusSeconds(600)));
                    return verdict;
                })));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

        Future<Opened> second =
                threads.submit(OrganizationJobs.captureCall(() -> open(workspace, OWN_PROVIDER, bound)));
        awaitWaiterOnPurseLock(holder.get());
        assertThat(second.isDone()).as("the second hold waits for the first").isFalse();
        insert.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(LlmBudgetHold.FITS);
        assertThat(second.get(10, TimeUnit.SECONDS).verdict()).isEqualTo(LlmBudgetHold.HELD_BY_OPEN_CALLS);
        assertThat(openBounds(workspace)).isEqualByComparingTo("0.80");
    }

    @Test
    void shouldReadTheSettledBalanceWhenAHoldWaitsForCompletion() throws Exception {
        long workspace = workspace("hold-complete", null, "1.00");
        var first = Objects.requireNonNull(
                open(workspace, OWN_PROVIDER, BigDecimal.ONE).call());
        var completion = LedgerCaller.in(
                workspace,
                () -> HeldTransaction.holdIn(
                        transactions,
                        jdbc,
                        () -> assertThat(recorder.complete(
                                        first, workspace, new LlmUsageEvent.CallUsage(50_000, 0, 0, 0, 0, 0)))
                                .isTrue()));

        var next = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> open(workspace, OWN_PROVIDER, new BigDecimal("0.90"))), threads);
        completion.commitAfter(next, () -> assertThat(next).isNotDone());

        assertThat(next.get(10, TimeUnit.SECONDS).verdict()).isEqualTo(LlmBudgetHold.FITS);
        assertThat(openBounds(workspace)).isEqualByComparingTo("0.90");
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

    @Test
    void shouldNotCreateAPurgedBudgetAgainWhenAProviderAnswersLate() {
        long workspace = workspace("hold-purge", "1.00", null);
        UUID id = Objects.requireNonNull(open(workspace, SHARED, DIME).call());
        transactions.executeWithoutResult(tx -> budgets.deleteWorkspaceData(workspace));
        LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.complete(id, workspace, new LlmUsageEvent.CallUsage(1, 0, 0, 0, 0, 0)));
        assertThat(jdbc.queryForList("SELECT purse FROM public.llm_workspace_budgets(?, NULL)", workspace))
                .isEmpty();
    }

    @Test
    void shouldRefuseToReadOrLockAnotherWorkspacesBudget() {
        long first = workspace("hold-scope-a", "1.00", null);
        long second = workspace("hold-scope-b", "2.00", null);
        assertThatThrownBy(() -> fixtureSql.read(rows ->
                        rows.queryForList("SELECT id FROM llm_budget WHERE workspace_id IN (?,?)", first, second)))
                .hasStackTraceContaining("no workspace is bound");
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForObject(
                    "SELECT set_config('hephaestus.owner_workspace', ?, true)", String.class, Long.toString(first));
            assertThat(jdbc.queryForList(
                            "SELECT workspace_id FROM llm_budget WHERE workspace_id IN (?,?)",
                            Long.class,
                            first,
                            second))
                    .containsExactly(first, first);
            assertThat(jdbc.update("UPDATE llm_budget SET monthly_usd = 0 WHERE workspace_id = ?", second))
                    .isZero();
            assertThatThrownBy(() ->
                            jdbc.queryForList("SELECT * FROM public.llm_workspace_budgets(?, 'INSTANCE')", second))
                    .hasStackTraceContaining("another workspace is bound");
            tx.setRollbackOnly();
        });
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
        LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.complete(first, workspace, new LlmUsageEvent.CallUsage(50_000, 0, 0, 0, 0, 0)));
        assertThat((BigDecimal) row(first).get("cost_usd")).isEqualByComparingTo("0.10");
        var second = open(workspace, OWN_PROVIDER, new BigDecimal("0.30"));
        assertThat(second.verdict()).isEqualTo(LlmBudgetHold.FITS);

        // The proxy ends a call that it refused before the send at zero.
        LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.complete(
                        Objects.requireNonNull(second.call()), workspace, LlmUsageEvent.CallUsage.NONE));
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.90")).verdict())
                .isEqualTo(LlmBudgetHold.FITS);
    }

    /** Compare with the ledger while every charge of the month still has its call row. */
    private void assertCurrentSpend(long workspace) {
        var month = MonthWindow.of(YearMonth.now(ZoneOffset.UTC));
        var retained = LedgerCaller.in(workspace, () -> usage.aggregateSpend(workspace, month.from(), month.to()));
        assertThat(budgets.read(workspace).own().spent())
                .isEqualByComparingTo(
                        retained.getOwnProviderConfirmedUsd().add(retained.getOwnProviderUpperBoundUsd()));
    }

    @Test
    void shouldCountASettlementOnceAndKeepTheChargeAfterRetention() {
        long workspace = workspace("hold-retention", null, "1.00");
        UUID id = Objects.requireNonNull(
                open(workspace, OWN_PROVIDER, BigDecimal.ONE).call());
        assertCurrentSpend(workspace);
        var measured = new LlmUsageEvent.CallUsage(300_000, 0, 0, 0, 0, 0);
        LedgerCaller.in(workspace, transactions, () -> recorder.complete(id, workspace, measured));
        assertCurrentSpend(workspace);
        LedgerCaller.in(workspace, transactions, () -> recorder.complete(id, workspace, measured));
        assertCurrentSpend(workspace);
        assertThat(jdbc.update("DELETE FROM llm_usage_event WHERE workspace_id = ? AND id = ?", workspace, id))
                .isOne();
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.41")).verdict())
                .isEqualTo(LlmBudgetHold.EXHAUSTED);
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.40")).verdict())
                .isEqualTo(LlmBudgetHold.FITS);
    }

    @Test
    void shouldIgnoreLastMonthsBalanceAndKeepALateSettlementOutOfThisMonth() {
        long workspace = workspace("hold-month", null, "1.00");
        UUID id = Objects.requireNonNull(
                open(workspace, OWN_PROVIDER, BigDecimal.ONE).call());
        jdbc.update("UPDATE llm_usage_event SET occurred_at = occurred_at - interval '1 month' WHERE id = ?", id);
        // The application cannot change the totals or the month of a budget, so the owner of the table does.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE llm_budget SET month_start = month_start - interval '1 month', open_usd = 1, upper_bound_usd = 1, unmeasured_calls = 1 WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                        workspace);

        assertThat(open(workspace, OWN_PROVIDER, DIME).verdict()).isEqualTo(LlmBudgetHold.FITS);
        assertCurrentSpend(workspace);
        LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.complete(id, workspace, new LlmUsageEvent.CallUsage(300_000, 0, 0, 0, 0, 0)));
        assertCurrentSpend(workspace);
        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.90")).verdict())
                .isEqualTo(LlmBudgetHold.FITS);
        assertThat(open(workspace, OWN_PROVIDER, DIME).verdict()).isEqualTo(LlmBudgetHold.HELD_BY_OPEN_CALLS);
    }

    /** A replica that stopped during a call leaves its row open; recovery settles it and keeps its bound. */
    @Test
    void shouldKeepTheBoundOfACallThatRecoverySettles() {
        long workspace = workspace("hold-crash", null, "1.00");
        UUID crashed = LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.open(call(
                        workspace,
                        OWN_PROVIDER,
                        new BigDecimal("0.80"),
                        Instant.now().minusSeconds(1))));

        ledgerPlaces.visit(recorder::recoverInstanceCalls);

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
        LedgerCaller.in(
                workspace,
                transactions,
                () -> recorder.open(new LlmUsageEvent.OpenCall(
                        workspace,
                        "MODEL_CAPABILITY_PROBE",
                        UsageSourceType.PROBE,
                        UUID.randomUUID(),
                        0,
                        null,
                        ModelKind.CHAT,
                        null,
                        "unpriced-model",
                        new LlmPriceSnapshot(
                                UsageFundingSource.WORKSPACE,
                                UsagePricingState.UNPRICED,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null),
                        null,
                        Instant.now().plusSeconds(600))));

        assertThat(open(workspace, OWN_PROVIDER, new BigDecimal("0.01")).verdict())
                .isEqualTo(LlmBudgetHold.UNVERIFIABLE);
    }

    /**
     * Nobody chose either budget of a new workspace. A priced call and a call of unknown price wait for the choice and
     * open no row. A free model's call opens its row.
     */
    @Test
    void shouldRefuseAPaidCallOfAPurseThatNobodyChoseAndOpenAFreeOne() {
        String slug = "hold-not-chosen";
        long workspace = workspaceService
                .createWorkspace(
                        slug,
                        "Hold " + slug,
                        slug + "-org",
                        AccountType.ORG,
                        persistUser(slug + "-owner").getId())
                .getId();

        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                boundJdbc -> boundJdbc.update(
                        "DELETE FROM llm_budget WHERE workspace_id = ? AND purse = 'INSTANCE'", workspace));
        assertThat(open(workspace, SHARED, DIME).verdict()).isEqualTo(LlmBudgetHold.NOT_CHOSEN);
        assertThat(open(workspace, snapshot(UsageFundingSource.WORKSPACE, UsagePricingState.UNPRICED), DIME)
                        .verdict())
                .isEqualTo(LlmBudgetHold.NOT_CHOSEN);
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
        BigDecimal personal = LedgerCaller.in(null, () -> usage.personalSpend(0L, month.from(), month.to()))
                .getShared();
        assertThat(open(workspace, SHARED, new BigDecimal("0.50")).verdict()).isEqualTo(LlmBudgetHold.FITS);

        assertThat(LedgerCaller.in(null, () -> usage.personalSpend(0L, month.from(), month.to()))
                        .getShared())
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

    /** The hold, then the row, in one transaction. */
    private Opened open(long workspace, LlmPriceSnapshot price, BigDecimal bound) {
        return LedgerCaller.in(workspace, transactions, () -> {
            var verdict = budget.hold(
                    workspace, UsageSourceType.MENTOR_ATTEMPT, price.fundingSource(), price.pricingState(), bound);
            if (verdict != LlmBudgetHold.FITS) return new Opened(verdict, null);
            return new Opened(
                    verdict,
                    recorder.open(call(workspace, price, bound, Instant.now().plusSeconds(600))));
        });
    }

    private static LlmUsageEvent.OpenCall call(
            long workspace, LlmPriceSnapshot price, BigDecimal bound, Instant settleAfter) {
        return new LlmUsageEvent.OpenCall(
                workspace,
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
                settleAfter);
    }

    private void awaitWaiterOnPurseLock(int holder) throws InterruptedException {
        Instant until = Instant.now().plusSeconds(10);
        while (!Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                Boolean.class,
                holder))) {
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
        BudgetFixtures.choose(jdbc, id, "INSTANCE", instanceCap == null ? null : new BigDecimal(instanceCap));
        BudgetFixtures.choose(jdbc, id, "WORKSPACE", ownProviderCap == null ? null : new BigDecimal(ownProviderCap));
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
