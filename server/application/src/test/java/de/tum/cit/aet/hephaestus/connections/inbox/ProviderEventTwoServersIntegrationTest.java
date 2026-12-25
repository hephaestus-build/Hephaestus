package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Two registries with different handlers work on one inbox, in one database and one process: each committed step happens
 * once, and no attempt at an event asks the provider before the time that it named for this event.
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
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspace;

    /** Its servers claim the events of this test alone. */
    private OwnInbox inbox;

    @BeforeEach
    void createWorkspace() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("two-servers")))
                .getId());
        jdbc.update("UPDATE workspace SET display_name = 'steps ' WHERE id = ?", workspace);
        inbox = new OwnInbox(context);
        inbox.ownWorkspace(workspace);
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    /** Records each call. A call before {@code until} fails as a rate limit of the provider does. */
    private static final class Provider {
        /** Longer than the test, so that no slow step of it reaches the end of the limit. */
        private static final Duration LIMIT = Duration.ofMinutes(5);

        private final List<Instant> calls = new CopyOnWriteArrayList<>();
        private volatile Instant until = Instant.MIN;
        private volatile int limitedCall = -1;

        void call() {
            Instant now = Instant.now();
            calls.add(now);
            if (calls.size() - 1 == limitedCall) until = now.plus(LIMIT);
            if (now.isBefore(until)) throw new ProviderReply.ThrottleException(until);
        }
    }

    /** For each step: ask the provider, then write once in the transaction that claims the step. */
    private class StepHandler implements ProviderEventHandler<JsonNode> {
        private final EventTypeKey key;
        private final Provider provider;

        StepHandler(String event, Provider provider) {
            this.key = new EventTypeKey(IntegrationKind.GITHUB, "installation." + event);
            this.provider = provider;
        }

        @Override
        public EventTypeKey key() {
            return key;
        }

        @Override
        public Class<JsonNode> payloadType() {
            return JsonNode.class;
        }

        /** Runs after {@code committed} steps, between the answer of the provider and the next write. */
        void beforeWrite(int committed) {}

        @Override
        public void handle(JsonNode payload, EventAttempt attempt) {
            for (int i = 0; i < STEPS; i++) {
                String step = "step." + i;
                String mark = Integer.toString(i);
                if (attempt.completed(step)) continue;
                provider.call();
                beforeWrite(i);
                transactions.executeWithoutResult(status -> {
                    if (attempt.claim(step)) {
                        jdbc.update(
                                "UPDATE workspace SET display_name = display_name || ? WHERE id = ?", mark, workspace);
                    }
                });
            }
            beforeWrite(STEPS);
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

    private InboxServer server(ProviderEventConsumerProperties properties, ProviderEventHandler<?>... handlers) {
        return new InboxServer(context, inbox, properties, List.of(), handlers);
    }

    private String state(long id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id));
    }

    private String steps() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT display_name FROM workspace WHERE id = ?", String.class, workspace));
    }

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
            var running = CompletableFuture.supplyAsync(first::runOnce, Thread::startVirtualThread);
            awaitLatch(stalled.stalled);
            String before = "steps " + "012".substring(0, committed);
            assertThat(steps()).isEqualTo(before);

            jdbc.update("UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", id);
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
        // The limit ends after the short window, so the event becomes a failed event at once.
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
            assertThat(Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT available_at FROM provider_event WHERE id = ?", Timestamp.class, id))
                            .toInstant())
                    .as("the stored time of the next attempt; the inbox keeps the whole milliseconds of the wait")
                    .isAfter(provider.until.minusMillis(1));

            // The limit ends.
            provider.until = Instant.MIN;
            jdbc.update("UPDATE provider_event SET available_at = clock_timestamp() WHERE id = ?", id);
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
            assertThat(steps()).isEqualTo("steps 012");
        }
    }
}
