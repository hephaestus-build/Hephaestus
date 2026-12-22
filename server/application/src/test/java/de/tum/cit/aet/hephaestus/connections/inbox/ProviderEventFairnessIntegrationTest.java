package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventClaimers.Slots;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Assignment;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ProviderEventFairnessIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private IntegrationMessageDispatcher dispatcher;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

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
        try (var pool = Executors.newFixedThreadPool(2 * Math.max(1, slots))) {
            for (int i = 0; i < 2 * Math.max(1, slots); i++) {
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
    @ValueSource(ints = {0, 1, 8})
    void shouldGiveQuietWorkspacesATurnWhenTwoServersRace(int slots) throws Exception {
        enqueue("busy", 3000);
        var quiet = new HashSet<>(Set.of(enqueue("quiet-a", 1), enqueue("quiet-b", 1), enqueue("quiet-c", 1)));
        var servers = List.of(new Slots(slots, dispatcher), new Slots(slots, dispatcher));
        if (slots == 0) {
            assertThat(race(servers, slots, System.nanoTime()))
                    .allSatisfy(c -> assertThat(c.assignment()).isEmpty());
            return;
        }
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
        var first = new Slots(8, dispatcher);
        for (int i = 0; i < 2; i++) {
            assertThat(first.claim(store, LEASE).orElseThrow().event().workspaceId())
                    .isEqualTo(busy);
        }
        long quiet = enqueue("quiet", 1);

        // A fresh server has no local turns. Only the two database leases can make the older events yield.
        assertThat(new Slots(8, dispatcher)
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
        var claims = race(List.of(new Slots(8, dispatcher), new Slots(8, dispatcher)), 8, start);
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

    @ParameterizedTest
    @ValueSource(ints = {1, 8})
    void shouldServeLateArrivalsWhileOtherHandlersStillRun(int slots) throws Exception {
        enqueue("slow", 3000);
        var servers = List.of(new Slots(slots, dispatcher), new Slots(slots, dispatcher));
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
    @ValueSource(ints = {1, 1000})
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
        assertThat(new Slots(8, dispatcher)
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
        var plan = new NamedParameterJdbcTemplate(jdbc)
                .queryForList(
                        "EXPLAIN (ANALYZE, BUFFERS) " + StoredEventHandling.claimSql(),
                        Map.of(
                                "providers",
                                List.of("github", "gitlab"),
                                "leaseSeconds",
                                LEASE.toSeconds(),
                                "keys",
                                List.of("GITHUB/repository.issues"),
                                "skipped",
                                "{}",
                                "afterTime",
                                Timestamp.from(Instant.EPOCH),
                                "afterId",
                                0L,
                                "served",
                                "{}",
                                "allowance",
                                2,
                                "relax",
                                relax,
                                "fullProvider",
                                ""),
                        String.class);
        LoggerFactory.getLogger(getClass())
                .info("Claim plan workspaces={} step={}\n{}", count, step, String.join("\n", plan));
    }

    @Test
    void shouldGiveANewWorkspaceATurnEvenWhenEachCompletionDropsAWorkspaceBelowItsShare() throws Exception {
        for (int i = 0; i < 8; i++) enqueue("sustained-" + i, 375);
        var claims = race(List.of(new Slots(8, dispatcher), new Slots(8, dispatcher)), 8, System.nanoTime());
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
        var server = new Slots(2, dispatcher);
        var first = server.claim(store, LEASE).orElseThrow();
        assertThat(first.event().workspaceId()).isEqualTo(busy);
        assertThat(server.claim(store, LEASE)).isEmpty();
        assertThat(store.complete(first.event().id(), first.event().leaseEpoch()))
                .isTrue();
        server.finished(first);
        assertThat(server.claim(store, LEASE).orElseThrow().event().workspaceId())
                .isEqualTo(quiet);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 8})
    void shouldKeepGitHubTurnsWhenGitLabStartsAnotherRound(int slots) {
        int busy = slots / 2;
        for (int i = 0; i < busy; i++) enqueue("burst-" + i, 100);
        var server = new Slots(slots, dispatcher);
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
        var servers = List.of(new Slots(8, dispatcher), new Slots(8, dispatcher));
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
        var server = new Slots(8, dispatcher);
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
        var server = new Slots(8, dispatcher);
        var next = CompletableFuture.supplyAsync(() -> server.claim(store, LEASE));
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
        var server = new Slots(1, dispatcher);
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
        var old = new Slots(8, dispatcher).claim(store, LEASE).orElseThrow().event();
        for (int i = 0; i < completed; i++)
            assertThat(store.claimStep(old.id(), old.leaseEpoch(), "step-" + i)).isTrue();
        var survivor = new Slots(8, dispatcher);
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
}
