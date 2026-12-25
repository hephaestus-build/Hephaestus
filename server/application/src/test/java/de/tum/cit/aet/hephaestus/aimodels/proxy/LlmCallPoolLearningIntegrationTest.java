package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures.databaseNow;
import static de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures.laterThanAnyTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPool;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a provider's limit does to all callers, on the rows two workers share: the limit falls, callers slow, nothing
 * fails, the limit recovers, conversations keep their reserve, and grants stay fair.
 */
class LlmCallPoolLearningIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private LlmCallPoolRepository pools;

    @Autowired
    private LlmCallPermitRepository rows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LlmModelResolver models;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private LlmCallPermits workerA;
    private LlmCallPermits workerB;

    @BeforeEach
    void setUp() {
        workerA = worker("a-" + UUID.randomUUID(), meters);
        workerB = worker("b-" + UUID.randomUUID(), meters);
    }

    @AfterEach
    void stopWorkers() {
        workerA.stop();
        workerB.stop();
    }

    /** A provider that serves at most {@code capacity} calls in flight and refuses the rest with a short pause. */
    private static final class FakeProvider {
        final AtomicInteger capacity;
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger served = new AtomicInteger();
        final AtomicInteger refused = new AtomicInteger();
        final Duration callTakes;

        FakeProvider(int capacity, Duration callTakes) {
            this.capacity = new AtomicInteger(capacity);
            this.callTakes = callTakes;
        }

        boolean call() throws InterruptedException {
            try {
                if (inFlight.incrementAndGet() > capacity.get()) {
                    refused.incrementAndGet();
                    return false;
                }
                Thread.sleep(callTakes.toMillis()); // NOPMD - simulated call duration
                served.incrementAndGet();
                return true;
            } finally {
                inFlight.decrementAndGet();
            }
        }
    }

    /** What the proxy does with one call: it waits for a grant, and after a refusal it takes its place in line again. */
    private void callUntilServed(FakeProvider provider, LlmCallPermits worker, long pool, UUID source, long workspace)
            throws InterruptedException {
        HttpHeaders pause = new HttpHeaders();
        pause.set(HttpHeaders.RETRY_AFTER, "1");
        while (true) {
            try (var permit = Objects.requireNonNull(worker.acquire(
                    pool,
                    AgentRunBand.BATCH,
                    new LlmCallPermits.Caller(workspace, source, 0, null, null),
                    () -> false,
                    Instant.now().plusSeconds(120)))) {
                if (provider.call()) {
                    permit.served(true);
                    return;
                }
                worker.learning().throttled(permit, 429, pause, true);
                permit.absorbed();
            }
        }
    }

    @Test
    void shouldSlowEveryCallerAndFailNoneWhenTheProviderRefusesThenRecover(TestReporter reporter) throws Exception {
        long pool = ownPool();
        var provider = new FakeProvider(4, Duration.ofMillis(200));

        long began = System.nanoTime();
        // A limit of eight keeps six reviews in flight, two more than the provider serves.
        runCallers(provider, pool, 12);
        Duration slowed = Duration.ofNanos(System.nanoTime() - began);

        assertThat(provider.served).hasValue(12);
        assertThat(provider.refused.get()).isPositive();
        var afterRefusals = pools.findById(pool).orElseThrow();
        assertThat(afterRefusals.getThrottledAt()).isNotNull();
        assertThat(rows.countActive(pool)).isZero();
        String slug = afterRefusals.getSlug();
        assertThat(meters.get(AgentMetrics.LLM_POOL_UPSTREAM_THROTTLED)
                        .tag("pool", slug)
                        .tag("status", "429")
                        .counter()
                        .count())
                .isPositive();
        assertThat(meters.get(AgentMetrics.LLM_POOL_UPSTREAM_ABSORBED)
                        .tag("pool", slug)
                        .counter()
                        .count())
                .isPositive();
        assertThat(meters.get(AgentMetrics.LLM_POOL_PERMITS_GRANTED)
                        .tag("pool", slug)
                        .tag("band", "batch")
                        .counter()
                        .count())
                .isPositive();
        int fell = afterRefusals.getLearnedLimit();

        // The provider has room again, and the mark of its last refusal grew old: the limit rises quickly.
        provider.capacity.set(64);
        jdbc.update("UPDATE llm_call_pool SET throttled_at=clock_timestamp()-interval '11 minutes' WHERE id=?", pool);
        runCallers(provider, pool, 16);

        int recovered = pools.findById(pool).orElseThrow().getLearnedLimit();
        assertThat(recovered).isGreaterThan(fell);
        reporter.publishEntry(Map.of(
                "callers12Seconds", Double.toString(slowed.toMillis() / 1000.0),
                "refusedAtCapacity4", provider.refused.toString(),
                "limitAfterRefusals", Integer.toString(fell),
                "limitAfterRecovery", Integer.toString(recovered)));
    }

    /** {@code LlmCallLimitOnAGpuTest} derives where the limit settles. Here two workers write what they learned. */
    @Test
    void shouldLowerTheLimitFromFirstTokensAloneWhenAServerQueuesAndNeverRefuses() {
        long pool = ownPool();
        String slug = slug(pool);
        setLimit(pool, 16);

        firstTokens(pool, Duration.ofMillis(50));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(pools.findById(pool).orElseThrow().getBaselineFirstTokenMs())
                                .isEqualTo(50));
        assertThat(delayDecreases(slug)).isZero();

        firstTokens(pool, Duration.ofSeconds(5));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(delayDecreases(slug)).isEqualTo(1));

        var row = pools.findById(pool).orElseThrow();
        assertThat(row.getLearnedLimit()).isEqualTo(11);
        assertThat(row.getThrottledAt()).isNotNull();
        assertThat(row.getNoCallBefore()).isNull();
        assertThat(row.getBaselineFirstTokenMs()).isEqualTo(50);
        assertThat(meters.get(AgentMetrics.GEN_AI_CLIENT_TIME_TO_FIRST_CHUNK)
                        .tag("pool", slug)
                        .tag("band", "batch")
                        .timer()
                        .count())
                .isEqualTo(16);
        assertThat(meters.get(AgentMetrics.GEN_AI_CLIENT_TIME_TO_FIRST_CHUNK)
                        .tag("pool", slug)
                        .tag("band", "interactive")
                        .timer()
                        .count())
                .isZero();
        assertThat(rows.countActive(pool)).isZero();
    }

    /** One window of eight calls of two workers, each with its first token after {@code wait}. */
    private void firstTokens(long pool, Duration wait) {
        for (int call = 0; call < 8; call++) {
            var worker = call % 2 == 0 ? workerA : workerB;
            try (var permit = admit(worker, pool, AgentRunBand.BATCH, 1)) {
                worker.learning().firstToken(permit, wait.toNanos(), true);
            }
        }
    }

    private double delayDecreases(String slug) {
        var counter = meters.find(AgentMetrics.LLM_POOL_LIMIT_DECREASES)
                .tag("pool", slug)
                .tag("cause", "delay")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldNotRaiseALimitThatFirstTokensWatchForACallThatDidNotStream() {
        long pool = ownPool();
        setLimit(pool, 4);
        jdbc.update("UPDATE llm_call_pool SET baseline_first_token_ms=900 WHERE id=?", pool);
        var composition = admit(workerA, pool, AgentRunBand.BATCH, 1);
        var held = List.of(admit(workerA, pool, AgentRunBand.BATCH, 1), admit(workerA, pool, AgentRunBand.BATCH, 1));

        composition.served(true);
        composition.close();
        held.forEach(LlmCallPermits.Permit::close);

        assertThat(limit(pool)).isEqualTo(4);
    }

    @Test
    void shouldLeaveASharedPoolAloneWhenAWorkspaceCredentialsCallIsSlow() {
        long pool = sharedPool();
        var call = admit(workerA, pool, AgentRunBand.BATCH, 1);

        workerA.learning().firstToken(call, Duration.ofMinutes(5).toNanos(), false);
        call.close();

        await().during(Duration.ofMillis(300))
                .atMost(Duration.ofSeconds(2))
                .untilAsserted(
                        () -> assertThat(pools.findById(pool).orElseThrow().getWindowSamples())
                                .isZero());
    }

    private void runCallers(FakeProvider provider, long pool, int callers) throws Exception {
        int before = provider.served.get();
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> running = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                LlmCallPermits worker = i % 2 == 0 ? workerA : workerB;
                UUID source = UUID.randomUUID();
                long workspace = 1L + i % 3;
                running.add(calls.submit(() -> {
                    callUntilServed(provider, worker, pool, source, workspace);
                    return null;
                }));
            }
            for (var call : running) call.get(120, TimeUnit.SECONDS);
        }
        assertThat(provider.served.get() - before).isEqualTo(callers);
    }

    @Test
    void shouldLowerTheLimitOnceForTheCallsThatStartedUnderIt() {
        long pool = ownPool();
        var first = admit(workerA, pool, AgentRunBand.BATCH, 1);
        var second = admit(workerB, pool, AgentRunBand.BATCH, 1);

        workerA.learning().throttled(first, 429, pause(1), true);
        workerB.learning().throttled(second, 429, pause(1), true);

        assertThat(limit(pool)).isEqualTo(5);
        first.close();
        second.close();

        clearCooldown(pool);
        var later = admit(workerA, pool, AgentRunBand.BATCH, 1);
        workerA.learning().throttled(later, 503, pause(1), true);
        later.close();
        assertThat(limit(pool)).isEqualTo(3);
        assertThat(meters.get(AgentMetrics.LLM_POOL_LIMIT_DECREASES)
                        .tag("pool", slug(pool))
                        .tag("cause", "refusal")
                        .counter()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void shouldWaitForTheProvidersPauseAcrossWorkersEvenForAConversation() {
        long pool = ownPool();
        var call = admit(workerA, pool, AgentRunBand.BATCH, 1);
        Instant asked = databaseNow(jdbc).plusSeconds(2);
        workerA.learning().throttled(call, 429, pause(2), true);
        call.close();
        assertThat(noCallBefore(pool)).isAfterOrEqualTo(asked);

        // The test holds the pause past any wait it makes, then ends it, both in the database's time.
        jdbc.update("UPDATE llm_call_pool SET no_call_before=clock_timestamp()+interval '1 hour' WHERE id=?", pool);
        assertThat(probe(workerB, pool, AgentRunBand.INTERACTIVE, 2, Duration.ofMillis(500)))
                .isNull();
        jdbc.update("UPDATE llm_call_pool SET no_call_before=clock_timestamp() WHERE id=?", pool);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> assertThat(probe(workerB, pool, AgentRunBand.INTERACTIVE, 2, Duration.ofMillis(300)))
                                .isNotNull());
    }

    @Test
    void shouldHoldAGrantThatAnotherWorkerMadeUntilARefusalsPauseEnds() throws Exception {
        long pool = ownPool();
        setMaximum(pool, 1);
        var held = admit(workerB, pool, AgentRunBand.BATCH, 2);
        // The waiting worker's admission rounds, counted: each one locks the pool's admission once.
        AtomicInteger rounds = new AtomicInteger();
        var countedPools = mock(LlmCallPoolRepository.class, delegatesTo(pools));
        doAnswer(invocation -> {
                    rounds.incrementAndGet();
                    return pools.lockAdmission(pool);
                })
                .when(countedPools)
                .lockAdmission(pool);
        var waiting = new LlmCallPermits(
                countedPools,
                rows,
                transactions,
                LlmCallPermitsTestFixtures.PROPERTIES,
                LlmCallPermitsTestFixtures.PERMIT_AGING,
                LlmCallPermitsTestFixtures.RECOVERY_POLL,
                "held-" + UUID.randomUUID(),
                new SimpleMeterRegistry(),
                models);
        AtomicBoolean ended = new AtomicBoolean();
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            var waiter = calls.submit(() -> acquire(waiting, pool, AgentRunBand.BATCH, 1, UUID.randomUUID(), ended));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(waiting(pool)).isEqualTo(1));
            UUID queued = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id FROM llm_call_permit WHERE pool_id=? AND state='WAITING'", UUID.class, pool));
            // Another worker granted it, and then a refusal paused the pool before its own worker found the grant. The
            // first statement locks the pool as a round does, so no round sees the grant without the pause.
            transactions.executeWithoutResult(status -> {
                jdbc.update(
                        "UPDATE llm_call_pool SET no_call_before=clock_timestamp()+interval '1 hour' WHERE id=?", pool);
                jdbc.update(
                        "UPDATE llm_call_permit SET state='ACTIVE',granted_at=clock_timestamp(),requests=1 WHERE id=? AND state='WAITING'",
                        queued);
            });
            held.close();

            // Rounds run one at a time, so once two more have started, a whole round ran under the pause.
            int before = rounds.get();
            await().atMost(Duration.ofSeconds(15)).until(() -> rounds.get() >= before + 2);
            assertThat(waiter.isDone()).isFalse();
            jdbc.update("UPDATE llm_call_pool SET no_call_before=clock_timestamp() WHERE id=?", pool);
            var permit = waiter.get(10, TimeUnit.SECONDS);
            assertThat(permit).isNotNull();
            Objects.requireNonNull(permit).close();
        } finally {
            waiting.stop();
        }
    }

    @Test
    void shouldLowerTheLimitThatAppliesWhenAnAdminsMaximumIsBelowTheLearnedOne() {
        long pool = ownPool();
        setLimit(pool, 64);
        setMaximum(pool, 16);
        var call = admit(workerA, pool, AgentRunBand.BATCH, 1);

        workerA.learning().throttled(call, 429, pause(1), true);
        call.close();

        assertThat(limit(pool)).isEqualTo(11);
    }

    @Test
    void shouldNotRaiseTheLimitForAServedCallThatStartedBeforeTheLastRefusal() {
        long pool = ownPool();
        var old = admit(workerA, pool, AgentRunBand.BATCH, 1);
        var refused = admit(workerA, pool, AgentRunBand.BATCH, 1);
        workerA.learning().throttled(refused, 429, pause(1), true);
        refused.close();
        int lowered = limit(pool);

        old.served(true);
        old.close();

        assertThat(limit(pool)).isEqualTo(lowered);
    }

    @Test
    void shouldNotRaiseTheLimitWhenItDoesNotBind() {
        long pool = ownPool();
        var alone = admit(workerA, pool, AgentRunBand.BATCH, 1);
        alone.served(true);
        alone.close();

        assertThat(limit(pool)).isEqualTo(8);
    }

    @Test
    void shouldRaiseTheLimitByOneForAWholeLimitOfServedCallsAfterARefusal() {
        long pool = ownPool();
        setLimit(pool, 4);
        jdbc.update("UPDATE llm_call_pool SET throttled_at=clock_timestamp() WHERE id=?", pool);

        for (int served = 0; served < 4; served++) {
            assertThat(limit(pool)).isEqualTo(4);
            // Three background calls fill the limit of four, so the limit binds when the first ends.
            var held = List.of(
                    admit(workerA, pool, AgentRunBand.BATCH, 1),
                    admit(workerA, pool, AgentRunBand.BATCH, 1),
                    admit(workerB, pool, AgentRunBand.BATCH, 2));
            held.getFirst().served(true);
            held.forEach(LlmCallPermits.Permit::close);
        }

        assertThat(limit(pool)).isEqualTo(5);
    }

    @Test
    void shouldNotLearnPastAnAdminsMaximum() {
        long pool = ownPool();
        setLimit(pool, 4);
        setMaximum(pool, 4);
        var held = List.of(
                admit(workerA, pool, AgentRunBand.BATCH, 1),
                admit(workerA, pool, AgentRunBand.BATCH, 1),
                admit(workerA, pool, AgentRunBand.BATCH, 1));
        assertThat(probe(workerB, pool, AgentRunBand.BATCH, 1, Duration.ofMillis(50)))
                .isNull();
        held.getFirst().served(true);
        held.forEach(LlmCallPermits.Permit::close);

        assertThat(limit(pool)).isEqualTo(4);
    }

    @Test
    void shouldKeepTheReserveForConversationsAsTheLimitFalls() {
        long pool = ownPool();
        List<LlmCallPermits.Permit> reviews = new ArrayList<>();
        // A limit of eight leaves six background calls and two for conversations.
        for (int i = 0; i < 6; i++) reviews.add(admit(workerA, pool, AgentRunBand.BATCH, 1));
        assertThat(probe(workerB, pool, AgentRunBand.BATCH, 1, Duration.ofMillis(50)))
                .isNull();

        // The limit falls to five, while the six reviews stay in flight. Its reserve of two still holds.
        workerA.learning().throttled(reviews.getFirst(), 429, pause(1), true);
        clearCooldown(pool);
        assertThat(limit(pool)).isEqualTo(5);
        var firstTurn = admit(workerB, pool, AgentRunBand.INTERACTIVE, 2);
        var secondTurn = admit(workerB, pool, AgentRunBand.INTERACTIVE, 2);
        assertThat(probe(workerB, pool, AgentRunBand.INTERACTIVE, 2, Duration.ofMillis(50)))
                .isNull();
        assertThat(probe(workerB, pool, AgentRunBand.BATCH, 1, Duration.ofMillis(50)))
                .isNull();

        firstTurn.close();
        secondTurn.close();
        reviews.forEach(LlmCallPermits.Permit::close);
    }

    @Test
    void shouldGiveTheSlotsOfAServerThatDiedMidCallBackOverThreeMinutesFromTheirReclaim() {
        long pool = ownPool();
        // A server holds the six background calls that a limit of eight allows, then dies: its grants stop renewing.
        for (int i = 0; i < 6; i++) admit(workerA, pool, AgentRunBand.BATCH, 1);
        // Their leases ran out 40 seconds before any server reclaims them, as when the replacement starts late.
        jdbc.update(
                "UPDATE llm_call_permit SET renewed_at = clock_timestamp() - make_interval(secs => ?)"
                        + " WHERE pool_id = ? AND state = 'ACTIVE'",
                LlmCallPermitsTestFixtures.PROPERTIES.permitLease().toSeconds() + 40,
                pool);

        // The first round reclaims them, and they still hold 6 × (1 − t/180) slots: 5 for the first 30 seconds. So the
        // replacement gets one of the six background slots back now, and a second call waits.
        List<LlmCallPermits.Permit> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            var call = briefly(workerB, pool, AgentRunBand.BATCH, 1);
            if (call != null) calls.add(call);
        }
        assertThat(calls).hasSize(1);
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_call_permit WHERE pool_id = ? AND lapsed", Long.class, pool)))
                .isEqualTo(6);
        // A conversation does not wait for the lapsed slots.
        assertThat(probe(workerB, pool, AgentRunBand.INTERACTIVE, 2, Duration.ofMillis(200)))
                .isNotNull();

        // Three minutes after the reclaim, every slot is back.
        jdbc.update(
                "UPDATE llm_call_permit SET closed_at = closed_at - interval '181 seconds' WHERE pool_id = ? AND lapsed",
                pool);
        for (int i = 0; i < 5; i++) calls.add(Objects.requireNonNull(briefly(workerB, pool, AgentRunBand.BATCH, 1)));
        assertThat(rows.countNotInteractive(pool)).isEqualTo(6);

        calls.forEach(LlmCallPermits.Permit::close);
    }

    @Test
    void shouldGrantInTurnBetweenWideAndNarrowReviewsAndWorkspaces() throws Exception {
        long pool = ownPool();
        setLimit(pool, 8);
        UUID wide = UUID.randomUUID();
        UUID narrow = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        // The wide review already holds its fill.
        List<LlmCallPermits.Permit> held = new ArrayList<>();
        for (int i = 0; i < 6; i++) held.add(admit(workerA, pool, AgentRunBand.BATCH, 1, wide));
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            AtomicBoolean ended = new AtomicBoolean();
            List<Future<LlmCallPermits.@Nullable Permit>> queued = new ArrayList<>();
            for (int i = 0; i < 20; i++)
                queued.add(calls.submit(() -> acquire(workerA, pool, AgentRunBand.BATCH, 1, wide, ended)));
            for (int i = 0; i < 4; i++)
                queued.add(calls.submit(() -> acquire(workerB, pool, AgentRunBand.BATCH, 1, narrow, ended)));
            for (int i = 0; i < 4; i++)
                queued.add(calls.submit(() -> acquire(workerB, pool, AgentRunBand.BATCH, 2, other, ended)));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(waiting(pool)).isEqualTo(28));

            // The wide review ends three of its calls. They go to the other workspace, which holds none.
            for (int i = 0; i < 3; i++) held.remove(0).close();
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(rows.countActive(pool)).isEqualTo(6));
            assertThat(activeOf(pool, other)).isEqualTo(3);
            assertThat(activeOf(pool, narrow)).isZero();
            assertThat(activeOf(pool, wide)).isEqualTo(3);

            // Now the first workspace holds less, so it gets the next call. Within it, the narrow review holds none, so
            // it goes first, although the wide review has five times its calls waiting.
            held.remove(0).close();
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(rows.countActive(pool)).isEqualTo(6));
            assertThat(activeOf(pool, other)).isEqualTo(3);
            assertThat(activeOf(pool, narrow)).isEqualTo(1);
            assertThat(activeOf(pool, wide)).isEqualTo(2);

            assertThat(waiting(pool)).isEqualTo(24);

            ended.set(true);
            for (var call : queued) {
                var permit = call.get(10, TimeUnit.SECONDS);
                if (permit != null) permit.close();
            }
            held.forEach(LlmCallPermits.Permit::close);
        }
    }

    @Test
    void shouldServeAConversationAtOnceBesideManyWaitingReviewCalls(TestReporter reporter) throws Exception {
        long pool = ownPool();
        setLimit(pool, 8);
        List<LlmCallPermits.Permit> held = new ArrayList<>();
        for (int i = 0; i < 6; i++) held.add(admit(workerA, pool, AgentRunBand.BATCH, 1));
        AtomicBoolean ended = new AtomicBoolean();
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<LlmCallPermits.@Nullable Permit>> queued = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                LlmCallPermits worker = i % 2 == 0 ? workerA : workerB;
                queued.add(calls.submit(() -> acquire(worker, pool, AgentRunBand.BATCH, 1, UUID.randomUUID(), ended)));
            }
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(waiting(pool)).isEqualTo(20));
            List<Long> latencies = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                long start = System.nanoTime();
                var turn = admit(i % 2 == 0 ? workerA : workerB, pool, AgentRunBand.INTERACTIVE, 2);
                latencies.add(System.nanoTime() - start);
                turn.close();
            }
            latencies.sort(Long::compare);
            long p50 = latencies.get(4);
            long p90 = latencies.get(8);
            reporter.publishEntry(Map.of(
                    "reviewWaiters", "20",
                    "turnP50Ms", Double.toString(p50 / 1_000_000.0),
                    "turnP90Ms", Double.toString(p90 / 1_000_000.0)));
            assertThat(p90).isLessThan(Duration.ofSeconds(1).toNanos());

            ended.set(true);
            for (var call : queued) {
                var permit = call.get(30, TimeUnit.SECONDS);
                if (permit != null) permit.close();
            }
        } finally {
            held.forEach(LlmCallPermits.Permit::close);
        }
    }

    @Test
    void shouldGrantWithoutLosingTimeToThePollWhenManyCallsArrive(TestReporter reporter) throws Exception {
        long pool = ownPool();
        setLimit(pool, 1000);
        // One call that waits for the poll takes longer than the whole test may.
        workerA = worker("a-" + UUID.randomUUID(), meters, Duration.ofMinutes(1));
        workerB = worker("b-" + UUID.randomUUID(), meters, Duration.ofMinutes(1));
        // A grant waits for its round, and one round serves all the room there is.
        var provider = new FakeProvider(1000, Duration.ofMillis(1));
        long began = System.nanoTime();
        runCallers(provider, pool, 40);
        Duration took = Duration.ofNanos(System.nanoTime() - began);
        reporter.publishEntry(Map.of("calls", "40", "seconds", Double.toString(took.toMillis() / 1000.0)));
        assertThat(took).isLessThan(Duration.ofSeconds(24));
    }

    @Test
    void shouldLeaveASharedPoolAloneWhenAWorkspaceCredentialIsRefused() {
        long pool = sharedPool();
        var call = admit(workerA, pool, AgentRunBand.BATCH, 1);

        assertThat(workerA.learning().throttled(call, 429, pause(30), false)).isNull();
        call.close();

        var row = pools.findById(pool).orElseThrow();
        assertThat(row.getNoCallBefore()).isNull();
        assertThat(row.getLearnedLimit()).isEqualTo(8);
        assertThat(row.getThrottledAt()).isNull();
    }

    @Test
    void shouldNotRaiseASharedPoolsLimitForAWorkspaceCredentialsServedCall() {
        long pool = sharedPool();
        var held = new ArrayList<LlmCallPermits.Permit>();
        for (int i = 0; i < 6; i++) held.add(admit(workerA, pool, AgentRunBand.BATCH, 1));

        held.getFirst().served(false);
        held.forEach(LlmCallPermits.Permit::close);

        assertThat(limit(pool)).isEqualTo(8);
    }

    @Test
    void shouldCloseAGrantThatAnotherWorkerMadeWhileTheCallEnded() throws Exception {
        long pool = ownPool();
        setLimit(pool, 2);
        setMaximum(pool, 2);
        var held = admit(workerA, pool, AgentRunBand.BATCH, 1);
        UUID source = UUID.randomUUID();
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            // The call ends with the grant that the other worker's round makes, before its own worker finds the grant.
            var waiter = calls.submit(() -> workerB.acquire(
                    pool,
                    AgentRunBand.BATCH,
                    new LlmCallPermits.Caller(1L, source, 0, null, null),
                    () -> activeOf(pool, source) > 0,
                    laterThanAnyTest()));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(waiting(pool)).isEqualTo(1));
            held.close();
            admit(workerA, pool, AgentRunBand.BATCH, 2).close();
            assertThat(waiter.get(10, TimeUnit.SECONDS)).isNull();
        }
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(rows.countActive(pool)).isZero());
    }

    @Test
    void shouldLetAWorkspaceCredentialSlowItsOwnModelsPool() {
        long pool = ownPool();
        var call = admit(workerA, pool, AgentRunBand.BATCH, 1);
        Instant asked = databaseNow(jdbc).plusSeconds(30);

        assertThat(workerA.learning().throttled(call, 429, pause(30), false)).isEqualTo(Duration.ofSeconds(30));
        call.close();

        var row = pools.findById(pool).orElseThrow();
        assertThat(row.getNoCallBefore()).isAfterOrEqualTo(asked);
        assertThat(row.getLearnedLimit()).isEqualTo(5);
    }

    @Test
    void shouldExportTheLimitAndTheWaitersFromTheDatabase() throws Exception {
        long pool = ownPool();
        String slug = slug(pool);
        setLimit(pool, 2);
        var held = admit(workerA, pool, AgentRunBand.BATCH, 1);
        AtomicBoolean ended = new AtomicBoolean();
        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            var waiter = calls.submit(() -> acquire(workerB, pool, AgentRunBand.BATCH, 1, UUID.randomUUID(), ended));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(waiting(pool)).isEqualTo(1));

            workerA.observeBacklog();

            assertThat(gauge(meters, AgentMetrics.LLM_POOL_LIMIT, slug)).isEqualTo(2);
            assertThat(meters.get(AgentMetrics.LLM_POOL_WAITERS)
                            .tag("pool", slug)
                            .tag("band", "batch")
                            .gauge()
                            .value())
                    .isEqualTo(1);
            ended.set(true);
            var permit = waiter.get(5, TimeUnit.SECONDS);
            if (permit != null) permit.close();
        }
        held.close();
    }

    @Test
    void shouldLabelAWorkspaceModelsOwnPoolWithoutNamingIt() {
        var pool = new LlmCallPool();
        pool.setSlug("own-workspace-model-" + UUID.randomUUID());
        pool.setDisplayName("Own");
        long id = pools.save(pool).getId();

        admit(workerA, id, AgentRunBand.BATCH, 1).close();

        assertThat(meters.get(AgentMetrics.LLM_POOL_PERMITS_GRANTED)
                        .tag("pool", LlmPoolMeters.WORKSPACE_MODELS_LABEL)
                        .tag("band", "batch")
                        .counter()
                        .count())
                .isPositive();
    }

    private static double gauge(MeterRegistry registry, String name, String slug) {
        return registry.get(name).tag("pool", slug).gauge().value();
    }

    private LlmCallPermits worker(String id, MeterRegistry registry) {
        return worker(id, registry, LlmCallPermitsTestFixtures.RECOVERY_POLL);
    }

    private LlmCallPermits worker(String id, MeterRegistry registry, Duration recoveryPoll) {
        return new LlmCallPermits(
                pools,
                rows,
                transactions,
                LlmCallPermitsTestFixtures.PROPERTIES,
                LlmCallPermitsTestFixtures.PERMIT_AGING,
                recoveryPoll,
                id,
                registry,
                models);
    }

    /** A pool as a model gets it from the database: dedicated, with no maximum. */
    private long ownPool() {
        var pool = new LlmCallPool();
        pool.setSlug("own-model-" + UUID.randomUUID());
        pool.setDisplayName("Own capacity");
        long id = pools.save(pool).getId();
        // These cases count from eight, which leaves room to fall and a reserve of two.
        jdbc.update("UPDATE llm_call_pool SET dedicated=TRUE,learned_limit=8 WHERE id=?", id);
        return id;
    }

    private long sharedPool() {
        var pool = new LlmCallPool();
        pool.setSlug("shared-" + UUID.randomUUID());
        pool.setDisplayName("Shared capacity");
        long id = pools.save(pool).getId();
        setLimit(id, 8);
        return id;
    }

    private void setLimit(long pool, int limit) {
        jdbc.update("UPDATE llm_call_pool SET learned_limit=? WHERE id=?", limit, pool);
    }

    private void setMaximum(long pool, int maximum) {
        jdbc.update("UPDATE llm_call_pool SET max_concurrent_calls=? WHERE id=?", maximum, pool);
    }

    private void clearCooldown(long pool) {
        jdbc.update("UPDATE llm_call_pool SET no_call_before=NULL WHERE id=?", pool);
    }

    private int limit(long pool) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT learned_limit FROM llm_call_pool WHERE id=?", Integer.class, pool));
    }

    private String slug(long pool) {
        return pools.findById(pool).orElseThrow().getSlug();
    }

    private long waiting(long pool) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_permit WHERE pool_id=? AND state='WAITING'", Long.class, pool));
    }

    private long activeOf(long pool, UUID source) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_permit WHERE pool_id=? AND source_id=? AND state='ACTIVE'",
                Long.class,
                pool,
                source));
    }

    private static HttpHeaders pause(int seconds) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Integer.toString(seconds));
        return headers;
    }

    private static LlmCallPermits.Permit admit(LlmCallPermits worker, long pool, AgentRunBand kind, long workspace) {
        return admit(worker, pool, kind, workspace, UUID.randomUUID());
    }

    private static LlmCallPermits.Permit admit(
            LlmCallPermits worker, long pool, AgentRunBand kind, long workspace, UUID source) {
        return Objects.requireNonNull(worker.acquire(
                pool,
                kind,
                new LlmCallPermits.Caller(workspace, source, 0, null, null),
                () -> false,
                laterThanAnyTest()));
    }

    private Instant noCallBefore(long pool) {
        return Objects.requireNonNull(pools.findById(pool).orElseThrow().getNoCallBefore());
    }

    private static LlmCallPermits.@Nullable Permit acquire(
            LlmCallPermits worker, long pool, AgentRunBand kind, long workspace, UUID source, AtomicBoolean ended) {
        return worker.acquire(
                pool,
                kind,
                new LlmCallPermits.Caller(workspace, source, 0, null, null),
                ended::get,
                Instant.now().plusSeconds(60));
    }

    /** A call that waits a moment for its grant and, once granted, stays in flight. */
    private static LlmCallPermits.@Nullable Permit briefly(
            LlmCallPermits worker, long pool, AgentRunBand kind, long workspace) {
        return worker.acquire(
                pool,
                kind,
                new LlmCallPermits.Caller(workspace, UUID.randomUUID(), 0, null, null),
                () -> false,
                Instant.now().plusMillis(300));
    }

    private static LlmCallPermits.@Nullable Permit probe(
            LlmCallPermits worker, long pool, AgentRunBand kind, long workspace, Duration wait) {
        var permit = worker.acquire(
                pool,
                kind,
                new LlmCallPermits.Caller(workspace, UUID.randomUUID(), 0, null, null),
                () -> false,
                Instant.now().plus(wait));
        if (permit != null) permit.close();
        return permit;
    }
}
