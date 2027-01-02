package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two registries with different handlers work on one inbox, in one database and one process: each committed step happens
 * once, no attempt at an event asks the provider before the time that it named for this event, and quiet workspaces start
 * soon while both registries work through a burst.
 */
class ProviderEventTwoServersIntegrationTest extends BaseIntegrationTest {

    private static final String KNOWN_TO_BOTH = "installation";
    private static final String KNOWN_TO_THE_NEWER = "installation_repositories";
    private static final int STEPS = 3;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private long workspace;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
        workspaces = fixtureSql.asCaller(workspaces);
        connections = fixtureSql.asCaller(connections);
        monitors = fixtureSql.asCaller(monitors);
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("two-servers"))
                .getId());
        fixtureRows.update("UPDATE workspace SET display_name = 'steps ' WHERE id = ?", workspace);
    }

    /** Records each call. A call before {@code until} fails as a rate limit of the provider does. */
    private static final class Provider {
        private final List<Instant> calls = new CopyOnWriteArrayList<>();
        private volatile Instant until = Instant.MIN;
        private volatile int limitedCall = -1;

        void call() {
            Instant now = Instant.now();
            calls.add(now);
            if (calls.size() - 1 == limitedCall) until = now.plusSeconds(2);
            if (now.isBefore(until)) throw new ProviderReply.ThrottleException(until);
        }
    }

    /** For each step: ask the provider, then write once in the transaction that claims the step. */
    private class StepHandler implements EventHandler {
        private final EventTypeKey key;
        private final Provider provider;

        StepHandler(String event, Provider provider) {
            this.key = new EventTypeKey(IntegrationKind.GITHUB, "installation." + event);
            this.provider = provider;
        }

        @Override
        public String tool() {
            return key.kind().path();
        }

        @Override
        public String eventName() {
            return key.eventType();
        }

        /** Runs after {@code committed} steps, between the answer of the provider and the next write. */
        void beforeWrite(int committed) {}

        @Override
        public Answer handle(Event event, EventSteps attempt) {
            for (int i = 0; i < STEPS; i++) {
                String step = "step." + i;
                String mark = Integer.toString(i);
                if (attempt.completed(step)) continue;
                provider.call();
                beforeWrite(i);
                transactions.executeWithoutResult(status -> {
                    if (attempt.claim(step)) {
                        fixtureRows.update(
                                "UPDATE workspace SET display_name = display_name || ? WHERE id = ?", mark, workspace);
                    }
                });
            }
            beforeWrite(STEPS);
            return new Answer.Done();
        }
    }

    /** Stops once after {@code committed} steps, as a server that lost its database or its processor does. */
    private final class StalledHandler extends StepHandler {
        private final int stopAfter;
        private final CountDownLatch stalled = new CountDownLatch(1);
        private final CountDownLatch resume = new CountDownLatch(1);

        StalledHandler(String event, Provider provider, int stopAfter) {
            super(event, provider);
            this.stopAfter = stopAfter;
        }

        @Override
        void beforeWrite(int committed) {
            if (committed != stopAfter) return;
            stalled.countDown();
            awaitLatch(resume);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private InboxServer server(ProviderEventConsumerProperties properties, EventHandler... handlers) {
        return new InboxServer(context, properties, List.of(), handlers);
    }

    private String state(long id) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id));
    }

    private String steps() {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT display_name FROM workspace WHERE id = ?", String.class, workspace));
    }

    @UnboundEntryPoint
    @ParameterizedTest(name = "lease lost after {0} steps, older server takes over: {1}, late writer first: {2}")
    @CsvSource({
        "0,false,false", "1,false,false", "2,false,false", "3,false,false",
        "0,false,true", "1,false,true", "2,false,true", "3,false,true",
        "0,true,false", "1,true,false", "2,true,false", "3,true,false",
        "0,true,true", "1,true,true", "2,true,true", "3,true,true"
    })
    void shouldApplyEachStepOnceWhenTheLeaseIsLostAfterAnyStep(
            int committed, boolean olderTakesOver, boolean lateWriterFirst) throws Exception {
        String route = olderTakesOver ? KNOWN_TO_BOTH : KNOWN_TO_THE_NEWER;
        var properties = ProviderEventConsumerPropertiesFixture.defaults();
        var provider = new Provider();
        var stalled = new StalledHandler(route, provider, committed);
        try (var first = server(properties, stalled);
                var newer = server(
                        properties,
                        new StepHandler(KNOWN_TO_BOTH, provider),
                        new StepHandler(KNOWN_TO_THE_NEWER, provider));
                var older = server(properties, new StepHandler(KNOWN_TO_BOTH, provider))) {
            long id = StoredEventHandling.stored(first.store, jdbc, workspace, "github.?.?." + route);
            var running = CompletableFuture.supplyAsync(first::runOnce);
            awaitLatch(stalled.stalled);
            String before = "steps " + "012".substring(0, committed);
            assertThat(steps()).isEqualTo(before);

            fixtureRows.update("UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", id);
            older.consumer.reap();
            assertThat(state(id)).isEqualTo("QUEUED");
            if (lateWriterFirst) {
                stalled.resume.countDown();
                assertThat(running.get(30, TimeUnit.SECONDS)).isTrue();
                assertThat(steps())
                        .as("the server without a lease writes nothing")
                        .isEqualTo(before);
                assertThat(state(id)).isEqualTo("QUEUED");
            }
            if (!olderTakesOver) {
                assertThat(older.runOnce())
                        .as("the older server does not know the route")
                        .isFalse();
            }
            assertThat((olderTakesOver ? older : newer).runOnce()).isTrue();
            assertThat(state(id)).isEqualTo("DONE");
            stalled.resume.countDown();
            assertThat(running.get(30, TimeUnit.SECONDS)).isTrue();

            assertThat(steps()).isEqualTo("steps 012");
            assertThat(state(id)).isEqualTo("DONE");
            // Only the read before the interrupted write is repeated.
            assertThat(provider.calls).hasSize(committed == STEPS ? STEPS : STEPS + 1);
            assertThat(newer.runOnce() || older.runOnce()).isFalse();
        }
    }

    @ParameterizedTest(name = "replay of a failed event: {0}")
    @ValueSource(booleans = {false, true})
    void shouldNotCallTheProviderBeforeItsTimeWhenAnotherServerRetriesOrReplays(boolean replay) {
        // The limit of two seconds ends after the short window, so the event becomes a failed event at once.
        var properties = ProviderEventConsumerPropertiesFixture.withTransientWindow(
                replay ? Duration.ofSeconds(1) : Duration.ofHours(6));
        var provider = new Provider();
        provider.limitedCall = 1;
        try (var first = server(properties, new StepHandler(KNOWN_TO_THE_NEWER, provider));
                var second = server(properties, new StepHandler(KNOWN_TO_THE_NEWER, provider));
                var older = server(properties, new StepHandler(KNOWN_TO_BOTH, provider))) {
            long id = StoredEventHandling.stored(first.store, jdbc, workspace, "github.?.?." + KNOWN_TO_THE_NEWER);
            assertThat(first.runOnce()).isTrue();
            assertThat(state(id)).isEqualTo(replay ? "DEAD" : "QUEUED");
            if (replay) {
                assertThat(second.store.replay(workspace, id, 42L)).isPresent();
            }
            assertThat(second.runOnce() || first.runOnce() || older.runOnce())
                    .as("the limit still holds")
                    .isFalse();

            var olderClaims = new AtomicInteger();
            await().atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(10))
                    .until(() -> {
                        if (older.runOnce()) olderClaims.incrementAndGet();
                        second.runOnce();
                        first.runOnce();
                        return "DONE".equals(state(id));
                    });

            assertThat(olderClaims).hasValue(0);
            assertThat(provider.calls).hasSize(STEPS + 1);
            assertThat(provider.calls.get(2)).isAfterOrEqualTo(provider.until);
            assertThat(steps()).isEqualTo("steps 012");
        }
    }

    /** Holds its slot for a fixed time. Both servers count in one order which event starts when. */
    private static final class SlowHandler implements EventHandler {
        private static final Duration WORK = Duration.ofMillis(50);

        private record Start(int order, long nanos) {}

        private final AtomicInteger starts;
        private final Map<String, Start> quiet;
        private final AtomicInteger handled = new AtomicInteger();

        SlowHandler(AtomicInteger starts, Map<String, Start> quiet) {
            this.starts = starts;
            this.quiet = quiet;
        }

        @Override
        public String tool() {
            return IntegrationKind.GITHUB.path();
        }

        @Override
        public String eventName() {
            return "repository.issues";
        }

        @Override
        public Answer handle(Event event, EventSteps attempt) {
            JsonNode payload = JsonMapper.shared().readTree(event.content());
            int order = starts.incrementAndGet();
            String delivery = payload.asString("");
            if (delivery.startsWith("quiet")) quiet.put(delivery, new Start(order, System.nanoTime()));
            try {
                Thread.sleep(WORK); // NOPMD - the handler keeps its slot for this time, by design
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return new Answer.Done();
            }
            handled.incrementAndGet();
            return new Answer.Done();
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldStartQuietWorkWithinTwoRoundsWhenTwoServersWorkThroughABurst() {
        int slots = 8;
        int burst = 3000;
        int quietWorkspaces = 10;
        int waves = 10;
        fixtureRows.update("""
                INSERT INTO provider_event
                  (workspace_id, provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                SELECT ?, 'github', 'github.busy.repo' || n || '.issues', 'GITHUB/repository.issues', 'busy:repo' || n,
                       'burst-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0 FROM generate_series(1, ?) n
                """, workspace, burst);
        for (int i = 0; i < quietWorkspaces; i++) {
            long installation = 40001L + i;
            String login = "Quiet" + i;
            var added = WorkspaceTestFixtures.persistInstallationWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.installationWorkspace(installation, login)
                            .withSlug("quiet-" + i),
                    installation);
            monitors.saveAndFlush(connectedRepository(added, login + "/app", installation));
        }
        // Only the owner of a table can tell the planner its size. PostgreSQL ignores ANALYZE from another role.
        PostgreSQLTestContainer.ownerJdbc()
                .execute(
                        "ANALYZE provider_event, workspace, connection, github.connected_repository, gitlab.connected_project");

        var starts = new AtomicInteger();
        var quiet = new ConcurrentHashMap<String, SlowHandler.Start>();
        var handlers = List.of(new SlowHandler(starts, quiet), new SlowHandler(starts, quiet));
        var properties = ProviderEventConsumerPropertiesFixture.withClaimers(slots);
        var receipts = new ArrayList<Long>();
        var waits = new ArrayList<Long>();
        int mostStartsBefore = 0;
        long left;
        try (var first = server(properties, handlers.get(0));
                var second = server(properties, handlers.get(1))) {
            first.start();
            second.start();
            await().atMost(Duration.ofSeconds(30)).until(() -> starts.get() >= 2 * slots);
            for (int wave = 0; wave < waves; wave++) {
                var arrived = new ConcurrentHashMap<String, SlowHandler.Start>();
                for (int i = 0; i < quietWorkspaces; i++) {
                    String delivery = "quiet-" + i + "-" + wave;
                    String installation = Long.toString(40001L + i);
                    long start = System.nanoTime();
                    assertThat(receiver.receive(
                                    IntegrationKind.GITHUB,
                                    new VerifiedEvent(
                                            "github.Quiet" + i + ".app.issues",
                                            new VerifiedEvent.Installation(
                                                    "https://github.com",
                                                    1L,
                                                    installation,
                                                    new VerifiedEvent.Work("Quiet" + i, "app")),
                                            false,
                                            List.of()),
                                    delivery,
                                    ("\"" + delivery + "\"").getBytes(StandardCharsets.UTF_8)))
                            .isEqualTo(new Stored(1));
                    receipts.add(System.nanoTime() - start);
                    arrived.put(delivery, new SlowHandler.Start(starts.get(), start));
                }
                await().atMost(Duration.ofSeconds(30))
                        .pollInterval(Duration.ofMillis(5))
                        .until(() -> quiet.keySet().containsAll(arrived.keySet()));
                for (var event : arrived.entrySet()) {
                    var started = Objects.requireNonNull(quiet.get(event.getKey()));
                    mostStartsBefore = Math.max(
                            mostStartsBefore, started.order() - event.getValue().order());
                    waits.add(started.nanos() - event.getValue().nanos());
                }
            }
            left = Objects.requireNonNull(fixtureRows.queryForObject(
                    "SELECT count(*) FROM provider_event WHERE workspace_id = ? AND state = 'QUEUED'",
                    Long.class,
                    workspace));
        }
        Collections.sort(receipts);
        Collections.sort(waits);
        LoggerFactory.getLogger(getClass())
                .info(
                        "Two registries, one database, under a burst: receipts={} receiptP99={} waitP99={} longestWait={} mostStartsBefore={} burstLeft={}",
                        receipts.size(),
                        p99(receipts),
                        p99(waits),
                        Duration.ofNanos(waits.getLast()),
                        mostStartsBefore,
                        left);

        assertThat(left).as("the burst outlasted every quiet event").isPositive();
        assertThat(handlers).allSatisfy(handler -> assertThat(handler.handled).hasPositiveValue());
        // Two rounds of all the slots of both servers.
        assertThat(mostStartsBefore).isLessThanOrEqualTo(2 * 2 * slots);
        assertThat(p99(receipts)).isLessThan(Duration.ofSeconds(2));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE state = 'DONE'", Integer.class))
                .as("each event that started ended once")
                .isEqualTo(starts.get());
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE lease_epoch > 1", Integer.class))
                .isZero();
    }

    private static Duration p99(List<Long> sorted) {
        return Duration.ofNanos(sorted.get(sorted.size() * 99 / 100 - 1));
    }
}
