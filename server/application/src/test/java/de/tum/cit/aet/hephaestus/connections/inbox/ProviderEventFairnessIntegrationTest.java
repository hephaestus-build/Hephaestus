package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventClaimers.Slots;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Assignment;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class ProviderEventFairnessIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final String LOGIN = "FanOutOrg";
    private static final byte[] BODY = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    private long enqueue(String name, int events) {
        long id = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name))
                .getId());
        jdbc.update("""
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                SELECT ?, 'github', 'github.' || ? || '.repo' || n || '.issues', ? || ':repo' || n, 'event-' || n,
                       '{}'::bytea, 'QUEUED', 0, 0, 0 FROM generate_series(1, ?) n
                """, id, name, name, events);
        return id;
    }

    private record TimedClaim(Slots server, Optional<Assignment> assignment, long elapsedMillis) {}

    private List<TimedClaim> race(List<Slots> servers, int slots, long start) throws Exception {
        var ready = new CountDownLatch(1);
        var results = new ArrayList<Future<TimedClaim>>();
        try (var pool = Executors.newFixedThreadPool(2 * slots)) {
            for (int i = 0; i < 2 * slots; i++) {
                var server = servers.get(i % 2);
                results.add(pool.submit(() -> {
                    ready.await();
                    var event = server.claim(store, LEASE);
                    return new TimedClaim(server, event, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }));
            }
            ready.countDown();
            var claims = new ArrayList<TimedClaim>();
            for (var result : results) claims.add(result.get(30, TimeUnit.SECONDS));
            return claims;
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 8})
    void shouldGiveQuietWorkspacesATurnWhenTwoServersRace(int slots) throws Exception {
        enqueue("busy", 3000);
        var quiet = new HashSet<>(Set.of(enqueue("quiet-a", 1), enqueue("quiet-b", 1), enqueue("quiet-c", 1)));
        assertThat(new Slots(0, resolver).claim(store, LEASE))
                .as("a server without slots")
                .isEmpty();
        var servers = List.of(new Slots(slots, resolver), new Slots(slots, resolver));
        int waves = 0;
        long longest = 0;
        long start = System.nanoTime();
        while (!quiet.isEmpty() && waves < 3) {
            waves++;
            for (var claim : race(servers, slots, start)) {
                var assignment = claim.assignment().orElseThrow();
                var event = assignment.event();
                claim.server().finished(assignment);
                if (quiet.remove(Objects.requireNonNull(event.workspaceId()))) {
                    longest = Math.max(longest, claim.elapsedMillis());
                }
                assertThat(store.complete(event.id(), event.leaseEpoch())).isTrue();
            }
        }
        LoggerFactory.getLogger(getClass())
                .info("Quiet wait slots={} waves={} longestMillis={}", slots, waves, longest);
        assertThat(quiet).isEmpty();
        // The two first snapshots can both see an idle workspace. Allow the initial race and two free-slot rounds.
        assertThat(waves).isLessThanOrEqualTo(slots == 1 ? 3 : 1);
        assertThat(longest).isLessThan(Duration.ofSeconds(2).toMillis());
    }

    @Test
    void shouldCountTwoLeasesHeldByAnotherServerBeforeTheFirstLocalTurn() {
        long busy = enqueue("busy", 100);
        var first = new Slots(8, resolver);
        for (int i = 0; i < 2; i++) {
            assertThat(first.claim(store, LEASE).orElseThrow().event().workspaceId())
                    .isEqualTo(busy);
        }
        long quiet = enqueue("quiet", 1);

        // A fresh server has no local turns. Only the two database leases can make the older events yield.
        assertThat(new Slots(8, resolver)
                        .claim(store, LEASE)
                        .orElseThrow()
                        .event()
                        .workspaceId())
                .isEqualTo(quiet);
    }

    @Test
    void shouldLimitEachWorkspaceAcrossBothServersUntilAllHaveTheirShare() throws Exception {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 8; i++) ids.add(enqueue("burst-" + i, i == 0 ? 3000 : 2));
        long start = System.nanoTime();
        var claims = race(List.of(new Slots(8, resolver), new Slots(8, resolver)), 8, start);
        LoggerFactory.getLogger(getClass())
                .info("Sixteen concurrent leases in {} ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        // No handler has returned. Both servers could commit new claims beside all the running handlers.
        for (int i = 0; i < ids.size(); i++) {
            Long id = ids.get(i);
            String prefix = "github.burst-" + i + ".repo";
            assertThat(claims)
                    .extracting(c -> c.assignment().orElseThrow().event())
                    .filteredOn(event -> id.equals(event.workspaceId()))
                    .hasSizeBetween(1, 3)
                    .allSatisfy(event -> assertThat(event.event().subject()).startsWith(prefix));
        }
    }

    @Test
    void shouldServeLateArrivalsWhileOtherHandlersStillRun() throws Exception {
        var slots = 8;
        enqueue("slow", 3000);
        var servers = List.of(new Slots(slots, resolver), new Slots(slots, resolver));
        var held = race(servers, slots, System.nanoTime());
        // Free one slot per server. The remaining handlers still hold their leases.
        var free = held.subList(0, 2);
        var waiting = new HashSet<>(Set.of(enqueue("late-a", 1), enqueue("late-b", 1), enqueue("late-c", 1)));
        long start = System.nanoTime();
        for (int round = 0; round < 2; round++) {
            for (var claim : free) {
                var old = claim.assignment().orElseThrow();
                assertThat(store.complete(old.event().id(), old.event().leaseEpoch()))
                        .isTrue();
                claim.server().finished(old);
            }
            free = race(servers, 1, start);
            for (var claim : free) {
                var event = claim.assignment().orElseThrow().event();
                waiting.remove(Objects.requireNonNull(event.workspaceId()));
            }
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        LoggerFactory.getLogger(getClass()).info("Late arrivals slots={} twoRoundsMillis={}", slots, elapsed);
        assertThat(waiting).isEmpty();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(2).toMillis());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void shouldLeaseTheOldestDueEventWithManyWorkspaces(int count) {
        long first = enqueue("oldest", 3000);
        jdbc.update("""
                WITH added AS (
                  INSERT INTO workspace (slug, display_name, account_login, account_type, status)
                  SELECT 'other-' || n, 'Other ' || n, 'other-' || n, 'ORG', 'ACTIVE'
                  FROM generate_series(2, ?) n RETURNING id
                )
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                SELECT id, 'github', 'github.other.repo.issues', id || ':repo', 'one', '{}'::bytea, 'QUEUED', 0, 0, 0 FROM added
                """, count);
        jdbc.execute("ANALYZE provider_event");
        jdbc.execute("ANALYZE workspace");
        explain(count, "first", false);
        assertThat(jdbc.queryForObject("""
                SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = 'event-1'
                """, String.class, first)).isEqualTo("LEASED");
        assertThat(new Slots(8, resolver)
                        .claim(store, LEASE)
                        .orElseThrow()
                        .event()
                        .workspaceId())
                .isEqualTo(first);
        explain(count, "at share", false);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event WHERE state = 'LEASED'", Integer.class))
                .isEqualTo(count == 1 ? 2 : 3);
        if (count == 1) explain(count, "spare capacity", true);
    }

    private void explain(int count, String step, boolean relax) {
        var plan = StoredEventHandling.explainClaim(
                jdbc, List.of("github", "gitlab"), List.of("GITHUB/repository.issues"), LEASE, relax);
        LoggerFactory.getLogger(getClass())
                .info("Claim plan workspaces={} step={}\n{}", count, step, String.join("\n", plan));
    }

    @Test
    void shouldGiveANewWorkspaceATurnEvenWhenEachCompletionDropsAWorkspaceBelowItsShare() throws Exception {
        for (int i = 0; i < 8; i++) enqueue("sustained-" + i, 375);
        var claims = race(List.of(new Slots(8, resolver), new Slots(8, resolver)), 8, System.nanoTime());
        long late = enqueue("late", 1);
        var server = claims.getFirst().server();
        var current = claims.getFirst().assignment().orElseThrow();
        // Keep the other fifteen handlers busy. At most one turn for each earlier workspace.
        for (int i = 0; i <= 8; i++) {
            assertThat(store.complete(current.event().id(), current.event().leaseEpoch()))
                    .isTrue();
            server.finished(current);
            current = server.claim(store, LEASE).orElseThrow();
            if (Long.valueOf(late).equals(current.event().workspaceId())) break;
        }
        assertThat(current.event().workspaceId()).isEqualTo(late);
    }

    @Test
    void shouldRotateWorkspacesWhenASecondProviderReservesOneOfTwoSlots() {
        long busy = enqueue("busy", 10);
        long quiet = enqueue("quiet", 1);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspaces.findById(busy).orElseThrow(), "https://gitlab.example.org");
        var server = new Slots(2, resolver);
        var first = server.claim(store, LEASE).orElseThrow();
        assertThat(first.event().workspaceId()).isEqualTo(busy);
        assertThat(server.claim(store, LEASE)).isEmpty();
        assertThat(store.complete(first.event().id(), first.event().leaseEpoch()))
                .isTrue();
        server.finished(first);
        assertThat(server.claim(store, LEASE).orElseThrow().event().workspaceId())
                .isEqualTo(quiet);
    }

    @Test
    void shouldKeepGitHubTurnsWhenGitLabStartsAnotherRound() {
        var slots = 8;
        int busy = slots / 2;
        for (int i = 0; i < busy; i++) enqueue("burst-" + i, 100);
        var server = new Slots(slots, resolver);
        var github = new ArrayList<Assignment>();
        for (int i = 0; i < slots - 1; i++)
            github.add(server.claim(store, LEASE).orElseThrow());

        long other = enqueue("other", 10);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspaces.findById(other).orElseThrow(), "https://gitlab.example.org");
        jdbc.update(
                "UPDATE provider_event SET provider = 'gitlab', subject = 'gitlab.?connection.1.push' WHERE workspace_id = ?",
                other);
        var gitlab = server.claim(store, LEASE).orElseThrow();
        long quiet = enqueue("quiet", 1);

        // Only GitLab can use the reserved slot. Refilling it must preserve the turn of each busy workspace.
        for (int turn = 0; turn <= busy; turn++) {
            finish(server, gitlab);
            gitlab = server.claim(store, LEASE).orElseThrow();
            assertThat(gitlab.event().workspaceId()).isEqualTo(other);
            finish(server, github.removeFirst());
            var next = server.claim(store, LEASE).orElseThrow();
            github.add(next);
            if (Long.valueOf(quiet).equals(next.event().workspaceId())) break;
        }
        assertThat(github.getLast().event().workspaceId()).isEqualTo(quiet);
    }

    @Test
    void shouldGiveAReturningThirdProviderATurnOnBothServers() throws Exception {
        var servers = List.of(new Slots(8, resolver), new Slots(8, resolver));
        for (int i = 0; i < servers.size(); i++) {
            enqueue("held-" + i, 6);
            long other = enqueue("held-other-" + i, 1);
            jdbc.update(
                    "UPDATE provider_event SET provider = 'gitlab', subject = 'gitlab.?connection.1.push' WHERE workspace_id = ?",
                    other);
            for (int slot = 0; slot < 7; slot++)
                assertThat(servers.get(i).claim(store, LEASE)).isPresent();
        }
        // Each server has one slot left. The quiet workspace has already had a turn on both.
        long quiet = enqueue("returning", 3);
        jdbc.update(
                "UPDATE provider_event SET provider = 'slack', subject = 'slack.T1.C1.message' WHERE workspace_id = ?",
                quiet);
        for (var server : servers) {
            var first = server.claim(store, LEASE).orElseThrow();
            assertThat(first.event().workspaceId()).isEqualTo(quiet);
            finish(server, first);
        }
        enqueue("github-busy", 32);
        long gitlab = enqueue("gitlab-busy", 32);
        jdbc.update(
                "UPDATE provider_event SET provider = 'gitlab', subject = 'gitlab.?connection.2.push' WHERE workspace_id = ?",
                gitlab);
        jdbc.update(
                "UPDATE provider_event SET available_at = clock_timestamp() WHERE workspace_id = ? AND state = 'QUEUED'",
                quiet);

        // Finish a turn for each busy provider, then one round for all three.
        for (int wave = 0; wave < 5; wave++) {
            var claims = race(servers, 1, System.nanoTime());
            for (var result : claims)
                finish(result.server(), result.assignment().orElseThrow());
            if (claims.stream()
                    .anyMatch(result -> Long.valueOf(quiet)
                            .equals(result.assignment().orElseThrow().event().workspaceId()))) return;
        }
        throw new AssertionError("The third provider missed the next round");
    }

    private void finish(Slots server, Assignment assignment) {
        assertThat(store.complete(assignment.event().id(), assignment.event().leaseEpoch()))
                .isTrue();
        server.finished(assignment);
    }

    @Test
    void shouldReserveTheLastSlotOnlyWhileAnotherProviderIsConnected() {
        var busy = enqueue("github-burst", 10);
        var server = new Slots(8, resolver);
        var active = new ArrayList<Assignment>();
        for (int i = 0; i < 8; i++) active.add(server.claim(store, LEASE).orElseThrow());
        var first = active.getFirst();
        assertThat(store.complete(first.event().id(), first.event().leaseEpoch()))
                .isTrue();
        server.finished(first);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspaces.findById(busy).orElseThrow(), "https://gitlab.example.org");
        assertThat(server.claim(store, LEASE)).isEmpty();
        long other = enqueue("gitlab-quiet", 1);
        jdbc.update(
                "UPDATE provider_event SET provider = 'gitlab', subject = 'gitlab.?connection.1.push' WHERE workspace_id = ?",
                other);
        assertThat(server.claim(store, LEASE).orElseThrow().event().workspaceId())
                .isEqualTo(other);
    }

    @Test
    void shouldReserveNoSlotForTheConnectionOfAPausedWorkspace() {
        enqueue("github-burst", 10);
        // A paused workspace keeps its connections active.
        var paused = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("gitlab-paused")));
        WorkspaceTestFixtures.connectGitLab(connections, paused, "https://gitlab.example.org");
        paused.suspend();
        paused = workspaces.save(paused);
        var server = new Slots(8, resolver);
        var active = new ArrayList<Assignment>();
        for (int i = 0; i < 8; i++) active.add(server.claim(store, LEASE).orElseThrow());

        paused.resume();
        workspaces.save(paused);
        finish(server, active.getFirst());
        assertThat(server.claim(store, LEASE)).isEmpty();
    }

    @Test
    void shouldSkipAnUncommittedClaimWithoutTakingItsSuccessor() throws Exception {
        long id = enqueue("rolling", 2);
        jdbc.update("UPDATE provider_event SET scope_key = 'rolling:one' WHERE workspace_id = ?", id);
        // The other server has leased the head but has not committed yet.
        var old = HeldTransaction.holdIn(transactions, jdbc, () -> {
            assertThat(jdbc.queryForObject("SELECT " + MaintenanceBarrier.LIFTED, Boolean.class))
                    .isTrue();
            assertThat(jdbc.update("""
                    UPDATE provider_event SET state = 'LEASED', lease_epoch = 1, attempt = 1,
                      leased_until = now() + interval '2 minutes'
                    WHERE workspace_id = ? AND delivery_key = 'event-1'
                    """, id)).isOne();
        });
        var server = new Slots(8, resolver);
        var next = CompletableFuture.supplyAsync(() -> server.claim(store, LEASE), Thread::startVirtualThread);
        old.commitAfter(next, () -> assertThat(next).isDone());
        assertThat(next.get()).isEmpty();
        assertThat(server.claim(store, LEASE)).isEmpty();
    }

    @Test
    void shouldRotateBetweenProvidersAndWithinEachWithOneSlot() {
        long first = enqueue("first", 3);
        long second = enqueue("second", 3);
        long third = enqueue("third", 3);
        jdbc.update(
                "UPDATE provider_event SET provider = 'gitlab', subject = 'gitlab.?connection.1.push' WHERE workspace_id = ?",
                third);
        var server = new Slots(1, resolver);
        for (long expected : List.of(first, third, second, third, first)) {
            var assignment = server.claim(store, LEASE).orElseThrow();
            var event = assignment.event();
            assertThat(event.workspaceId()).isEqualTo(expected);
            assertThat(store.complete(event.id(), event.leaseEpoch())).isTrue();
            server.finished(assignment);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void shouldResumeOnlyUncommittedStepsOnAnotherServerAfterACrash(int completed) {
        enqueue("crash", 1);
        var old = new Slots(8, resolver).claim(store, LEASE).orElseThrow().event();
        for (int i = 0; i < completed; i++)
            assertThat(store.claimStep(old.id(), old.leaseEpoch(), "step-" + i)).isTrue();
        var survivor = new Slots(8, resolver);
        assertThat(survivor.claim(store, LEASE)).isEmpty();
        jdbc.update("UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", old.id());
        store.reapExpired(10);
        var resumed = survivor.claim(store, LEASE).orElseThrow().event();
        assertThat(resumed.id()).isEqualTo(old.id());
        assertThat(resumed.leaseEpoch()).isGreaterThan(old.leaseEpoch());
        assertThat(store.complete(old.id(), old.leaseEpoch())).isFalse();
        for (int i = 0; i < 2; i++) {
            assertThat(store.claimStep(resumed.id(), resumed.leaseEpoch(), "step-" + i))
                    .isEqualTo(i >= completed);
        }
        assertThat(store.complete(resumed.id(), resumed.leaseEpoch())).isTrue();
    }

    /** Holds its slot for a fixed time. Both servers count in one order which event starts when. */
    private static final class SlowHandler implements ProviderEventHandler<JsonNode> {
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
        public EventTypeKey key() {
            return new EventTypeKey(IntegrationKind.GITHUB, "repository.issues");
        }

        @Override
        public Class<JsonNode> payloadType() {
            return JsonNode.class;
        }

        @Override
        public void handle(JsonNode payload, EventAttempt attempt) {
            int order = starts.incrementAndGet();
            String delivery = payload.asString("");
            if (delivery.startsWith("quiet")) quiet.put(delivery, new Start(order, System.nanoTime()));
            try {
                Thread.sleep(WORK); // NOPMD - the handler keeps its slot for this time, by design
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            handled.incrementAndGet();
        }
    }

    /** Two registries work on one inbox, in one database and one process. */
    @Test
    void shouldStartQuietWorkWithinTwoRoundsWhenTwoServersWorkThroughABurst() {
        long workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("burst"))
                .getId());
        int slots = 8;
        int burst = 1000;
        int quietWorkspaces = 10;
        int waves = 2;
        jdbc.update("""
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
            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(added, login + "/app", installation));
        }
        jdbc.execute("ANALYZE provider_event, workspace, connection, repository_to_monitor");

        var starts = new AtomicInteger();
        var quiet = new ConcurrentHashMap<String, SlowHandler.Start>();
        var handlers = List.of(new SlowHandler(starts, quiet), new SlowHandler(starts, quiet));
        var properties = ProviderEventConsumerPropertiesFixture.withClaimers(slots);
        var receipts = new ArrayList<Long>();
        var waits = new ArrayList<Long>();
        int mostStartsBefore = 0;
        long left;
        try (var first = new InboxServer(context, properties, List.of(), handlers.get(0));
                var second = new InboxServer(context, properties, List.of(), handlers.get(1))) {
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
                                                    installation,
                                                    new VerifiedEvent.Work("Quiet" + i, "app")),
                                            false,
                                            Map.of(GitHubSubjectKeyDeriver.INSTALLATION_ID, installation)),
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
            left = Objects.requireNonNull(jdbc.queryForObject(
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
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event WHERE state = 'DONE'", Integer.class))
                .as("each event that started ended once")
                .isEqualTo(starts.get());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event WHERE lease_epoch > 1", Integer.class))
                .isZero();
    }

    private static Duration p99(List<Long> sorted) {
        return Duration.ofNanos(sorted.get(sorted.size() * 99 / 100 - 1));
    }

    @Test
    void shouldKeepTheSameReceiptCostWhenOtherWorkspacesMonitorOtherRepositories(
            @Autowired SqlStatementCounter statements) {
        var recipient = workspace("receipt", 20001L);
        var small = measureReceipts(statements, 1);
        jdbc.update("""
                WITH added AS (
                    INSERT INTO workspace (slug, display_name, account_login, account_type, status)
                    SELECT 'other-' || n, 'Other ' || n, 'other-' || n, 'ORG', 'ACTIVE'
                    FROM generate_series(2, 1000) n RETURNING id
                ), connected AS (
                    INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin,
                                            github_installation_id, config)
                    SELECT id, 'GITHUB', CAST(30000 + id AS text), 'ACTIVE', 'https://github.com', 'https://github.com',
                           30000 + id, '{"mode":"GITHUB_APP"}'
                    FROM added RETURNING workspace_id
                )
                INSERT INTO repository_to_monitor (workspace_id, native_id, name_with_owner, generated_paths)
                SELECT workspace_id, 30000 + workspace_id, 'other-' || workspace_id || '/app', '[]'::jsonb FROM connected
                """);
        jdbc.execute("ANALYZE workspace, connection, repository_to_monitor");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace", Long.class))
                .isEqualTo(1000L);
        assertThat(measureReceipts(statements, 1000)).isEqualTo(small);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Long.class, recipient.getId()))
                .isEqualTo(202L);
    }

    private long measureReceipts(SqlStatementCounter statements, int workspaces) {
        var event = issue("20001");
        String prefix = "receipt-" + workspaces + "-";
        assertThat(receiver.receive(IntegrationKind.GITHUB, event, prefix + "warmup", BODY))
                .isEqualTo(new Stored(1));
        long[] times = new long[100];
        long count = 0;
        for (int i = 0; i < times.length; i++) {
            String delivery = prefix + i;
            long start = System.nanoTime();
            var receipt = statements.measureIncludingChildren(
                    () -> receiver.receive(IntegrationKind.GITHUB, event, delivery, BODY));
            times[i] = System.nanoTime() - start;
            assertThat(receipt.value()).isEqualTo(new Stored(1));
            if (i == 0) count = receipt.statements();
            assertThat(receipt.statements()).isPositive().isEqualTo(count);
        }
        Arrays.sort(times);
        var p99 = Duration.ofNanos(times[98]);
        LoggerFactory.getLogger(getClass())
                .info(
                        "Webhook receipt workspaces={} samples={} statements={} p99={}",
                        workspaces,
                        times.length,
                        count,
                        p99);
        assertThat(p99).isLessThan(ProviderEventReceiver.DEADLINE);
        return count;
    }

    /** An event of the repository that the workspaces monitor, from one installation of our app. */
    private static VerifiedEvent issue(String installation) {
        return new VerifiedEvent(
                "github." + LOGIN + ".app.issues",
                new Installation("https://github.com", installation, new Work(LOGIN, "app")),
                false,
                Map.of(GitHubSubjectKeyDeriver.INSTALLATION_ID, installation));
    }

    private Workspace workspace(String slug, long installation) {
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, LOGIN).withSlug(slug),
                installation);
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNativeId(installation);
        monitor.setNameWithOwner(LOGIN + "/app");
        monitors.save(monitor);
        return workspace;
    }

    @Test
    void findsTheNextSupportedScopeBehindAnUnknownRoute() {
        var existing = StoredEventHandling.handler(
                new EventTypeKey(IntegrationKind.GITHUB, "installation.installation"), _ -> {});
        try (var server =
                new InboxServer(context, ProviderEventConsumerPropertiesFixture.defaults(), List.of(), existing)) {
            jdbc.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                    SELECT 'github', 'github.fixture.repo' || n || '.future', 'GITHUB/repository.future',
                           'scope-' || n, 'event-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0 FROM generate_series(1, 3000) n
                    """);
            long id = StoredEventHandling.stored(server.store, jdbc, null, "github.?.?.installation");
            jdbc.execute("ANALYZE provider_event");
            var plan = StoredEventHandling.explainClaim(
                    jdbc, List.of("github"), List.of(existing.key().handlerKey()), Duration.ofMinutes(2), false);
            LoggerFactory.getLogger(getClass()).info("Claim behind unsupported events\n{}", String.join("\n", plan));
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("LEASED");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0",
                            Integer.class))
                    .isEqualTo(3000);
        }
    }

    /** Every waiting event is due at once when the credential works again. */
    @Test
    void shouldGiveOtherWorkspacesTheirTurnWhenManyEventsStopWaiting() {
        var busy = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("busy"));
        WorkspaceTestFixtures.connectGitLab(connections, busy, "https://gitlab.example.org");
        jdbc.update("""
                INSERT INTO provider_event
                  (workspace_id, provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures,
                   lease_epoch, credential_wait_started_at, received_at, available_at)
                SELECT ?, 'gitlab', 'gitlab.?connection.7.note', NULL, 'busy:' || n, 'event-' || n, '{}'::bytea, 'QUEUED', 0, 0,
                       1, now(), now() - interval '1 day', now() - interval '1 day' FROM generate_series(1, 300) n
                """, busy.getId());
        credential(busy, false);
        jdbc.execute("ANALYZE provider_event");
        LoggerFactory.getLogger(getClass())
                .info(
                        "Claim plan with waiting events\n{}",
                        String.join(
                                "\n",
                                StoredEventHandling.explainClaim(
                                        jdbc, List.of("gitlab"), List.of("GITLAB/note"), LEASE, false)));
        assertThat(StoredEventHandling.claim(store, resolver, LEASE)).isEmpty();
        credential(busy, true);
        var quiet = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("quiet"));
        WorkspaceTestFixtures.connectGitLab(connections, quiet, "https://gitlab.example.org");
        StoredEventHandling.stored(store, jdbc, quiet.getId(), "gitlab.?connection.7.note");

        var slots = new Slots(8, resolver);
        var served = new ArrayList<Long>();
        for (int slot = 0; slot < 8; slot++) {
            slots.claim(store, LEASE)
                    .map(Assignment::event)
                    .map(ProviderEventStore.Claimed::workspaceId)
                    .ifPresent(served::add);
        }

        assertThat(served.subList(0, 3)).contains(quiet.getId());
    }

    private void credential(Workspace workspace, boolean accepted) {
        long workspaceId = Objects.requireNonNull(workspace.getId());
        Long connection =
                jdbc.queryForObject("SELECT id FROM connection WHERE workspace_id = ?", Long.class, workspaceId);
        problems.report(
                Objects.requireNonNull(connection), workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, accepted);
    }
}
