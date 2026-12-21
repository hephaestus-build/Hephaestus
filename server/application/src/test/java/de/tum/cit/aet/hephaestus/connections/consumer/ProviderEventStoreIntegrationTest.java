package de.tum.cit.aet.hephaestus.connections.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventStore.Arrival;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventStore.Claimed;
import de.tum.cit.aet.hephaestus.connections.handler.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.spi.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.metrics.IntegrationCoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGraphQlFailures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.ref.Reference;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class ProviderEventStoreIntegrationTest extends BaseIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(5);

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventRepository events;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private WorkspaceRepository workspaces;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    private static Arrival arrival(String subject, String delivery) {
        return new Arrival(
                null,
                "github",
                subject,
                delivery,
                Map.of("X-GitHub-Event", "issues"),
                ("{\"delivery\":\"" + delivery + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    @Autowired
    private IntegrationPoisonHandler poison;

    private Claimed nextAttempt(long id) {
        assertThat(jdbc.update(
                        "UPDATE provider_event SET available_at = clock_timestamp() WHERE id = ? AND state = 'QUEUED'",
                        id))
                .isOne();
        Claimed next = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(next.id()).isEqualTo(id);
        return next;
    }

    @Test
    void shouldClaimOnlyARemovalNoticeOfAPausedWorkspace() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-claim"));
        // The rename has the subject scope of the notice, and is older.
        long rename = StoredEventHandling.stored(store, jdbc, workspace.getId(), "slack.T1.workspace.channel_rename");
        long notice = StoredEventHandling.stored(store, jdbc, workspace.getId(), "slack.T1.workspace.app_uninstalled");
        workspace.suspend();
        workspace = workspaces.save(workspace);

        assertThat(StoredEventHandling.claim(store, LEASE))
                .get()
                .extracting(Claimed::id)
                .isEqualTo(notice);
        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();

        workspace.resume();
        workspaces.save(workspace);
        assertThat(StoredEventHandling.claim(store, LEASE))
                .get()
                .extracting(Claimed::id)
                .isEqualTo(rename);
    }

    private static Throwable badGateway() {
        return WebClientResponseException.create(
                502, "Bad Gateway", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void keepsRetryingUntilTheFirstTransientFailureIsSixHoursOld(boolean gitLab) {
        Throwable failure = gitLab ? GitLabGraphQlFailures.exhaustedBadGateway() : badGateway();
        if (gitLab) assertThat(failure).hasCauseInstanceOf(RuntimeException.class);
        store.store(List.of(arrival("github.?.?.installation", "outage")));
        jdbc.update(
                "UPDATE provider_event SET received_at = clock_timestamp() - interval '1 day' WHERE delivery_key = 'outage'");
        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        long id = first.id();
        poison.handleFailure(first, failure);
        Claimed second = nextAttempt(id);
        assertThat(second.transientSince()).isNotNull();
        poison.handleFailure(second, failure);
        Claimed third = nextAttempt(id);
        assertThat(third.transientSince()).isEqualTo(second.transientSince());
        assertThat(third.failures()).isZero();
        poison.handleFailure(third, failure);
        jdbc.update(
                "UPDATE provider_event SET transient_since = clock_timestamp() - interval '6 hours 1 minute' WHERE id = ?",
                id);
        poison.handleFailure(nextAttempt(id), failure);
        assertThat(jdbc.queryForObject(
                        "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                .isEqualTo((gitLab ? Objects.requireNonNull(failure.getCause()) : failure)
                        .getClass()
                        .getName());
        assertThat(store.replay(null, id, 42L)).isPresent();
        Claimed replay = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(replay.transientSince()).isNull();
        assertThat(replay.event().payload()).containsExactly(first.event().payload());
    }

    @Test
    void unknownFailureStillEndsAtTheAttemptLimit() {
        store.store(List.of(arrival("github.?.?.installation", "unknown")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        long id = claimed.id();
        for (int attempt = 1; attempt < 10; attempt++) {
            poison.handleFailure(claimed, new IllegalStateException());
            claimed = nextAttempt(id);
            assertThat(claimed.failures()).isEqualTo(attempt);
        }
        poison.handleFailure(claimed, new IllegalStateException());
        assertThat(jdbc.queryForObject(
                        "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                .isEqualTo(IllegalStateException.class.getName());
    }

    @Test
    void contentionPreservesTheWindowAndUnknownFailureResetsIt() {
        store.store(List.of(arrival("github.?.?.installation", "busy")));
        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        long id = first.id();
        poison.retry(first, ProviderEventStore.RetryKind.BUSY);
        Claimed second = nextAttempt(id);
        assertThat(second.transientSince()).isNull();
        poison.handleFailure(second, badGateway());
        Claimed third = nextAttempt(id);
        assertThat(third.transientSince()).isNotNull();
        poison.retry(third, ProviderEventStore.RetryKind.BUSY);
        Claimed fourth = nextAttempt(id);
        assertThat(fourth.transientSince()).isEqualTo(third.transientSince());
        poison.handleFailure(fourth, new IllegalStateException());
        Claimed fifth = nextAttempt(id);
        assertThat(fifth.transientSince()).isNull();
        assertThat(fifth.failures()).isOne();
        poison.handleFailure(fifth, new PayloadParsingException("invalid"));
        assertThat(jdbc.queryForObject(
                        "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                .isEqualTo(PayloadParsingException.class.getName());
    }

    @Test
    void leavesAnUnsupportedProviderQueuedWithoutBlockingOtherProviders() {
        var version = new Arrival(null, "figma", "figma.file.version", "version", Map.of(), new byte[0]);
        store.store(List.of(version, arrival("github.?.?.installation", "installation")));

        assertThat(StoredEventHandling.claim(store, LEASE))
                .map(ProviderEventStoreIntegrationTest::delivery)
                .contains("installation");
        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = 'version' AND attempt = 0",
                        String.class))
                .isEqualTo("QUEUED");
    }

    @Test
    void shouldClaimNoEventWhileAMigrationRunsAndClaimItOnceTheMigrationEnds() throws Exception {
        assertThat(store.store(List.of(arrival("github.?.?.installation", "barrier"))))
                .isEqualTo(1);

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();
        }

        assertThat(StoredEventHandling.claim(store, LEASE))
                .map(ProviderEventStoreIntegrationTest::delivery)
                .contains("barrier");
    }

    @Test
    void shouldRefuseANewEventLeaseOfAnyStatementShapeWhileAMigrationRuns() throws Exception {
        store.store(List.of(arrival("github.?.?.installation", "shape")));

        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(
                            () -> jdbc.update("UPDATE provider_event e SET state = 'LEASED', attempt = e.attempt + 1,"
                                    + " lease_epoch = (e.lease_epoch + 1),"
                                    + " leased_until = clock_timestamp() + interval '1 minute'"
                                    + " WHERE e.delivery_key = 'shape'"))
                    .hasMessageContaining("takes no new lease");
            // A lease at the same epoch is still a new lease.
            assertThatThrownBy(() -> jdbc.update("UPDATE provider_event SET state = 'LEASED',"
                            + " leased_until = clock_timestamp() + interval '1 minute'"
                            + " WHERE delivery_key = 'shape' AND state = 'QUEUED'"))
                    .hasMessageContaining("takes no new lease");
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE delivery_key = 'shape'", String.class))
                    .isEqualTo("QUEUED");
        }
        assertThat(StoredEventHandling.claim(store, LEASE))
                .map(ProviderEventStoreIntegrationTest::delivery)
                .contains("shape");
    }

    @Test
    void shouldLetAnEventClaimedBeforeAMigrationRenewAndCompleteWhileTheMigrationRuns() throws Exception {
        store.store(List.of(arrival("github.?.?.installation", "in-flight")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.renew(claimed.id(), claimed.leaseEpoch(), LEASE)).isTrue();
            assertThat(store.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
        }
    }

    @Test
    void shouldStoreADeliveryOnceWhenTheProviderSendsItAgain() {
        assertThat(store.store(List.of(arrival("github.?.?.installation", "d-1"))))
                .isEqualTo(1);
        assertThat(store.store(List.of(arrival("github.?.?.installation", "d-1"))))
                .isZero();

        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(claimed.workspaceId()).isNull();
        assertThat(claimed.event().subject()).isEqualTo("github.?.?.installation");
        assertThat(claimed.event().header("X-GitHub-Event")).isEqualTo("issues");
        assertThat(new String(claimed.event().payload(), StandardCharsets.UTF_8))
                .contains("d-1");
        assertThat(claimed.attempt()).isEqualTo(1);
        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();
    }

    @Test
    void shouldSerializeEveryInstallationControlEventEvenWhenItsSubjectNamesAnOrganization() {
        store.store(List.of(
                arrival("github.?.?.installation", "global-install"),
                arrival("github.?.?.installation_repositories", "global-repositories"),
                arrival("github.org.?.installation_target", "global-target")));

        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT scope_key) FROM provider_event WHERE delivery_key LIKE ?",
                        Integer.class,
                        "global-%"))
                .isEqualTo(1);
        assertThat(store.complete(first.id(), first.leaseEpoch())).isTrue();
        assertThat(StoredEventHandling.claim(store, LEASE)).isPresent();
    }

    @Test
    void shouldKeepTheOrderOfAScopeAndRunOtherScopesBesideIt() {
        store.store(List.of(
                arrival("github.?.?.installation", "a-1"),
                arrival("github.?.?.installation_repositories", "a-2"),
                arrival("github.?.?.other", "a-3")));
        jdbc.update("UPDATE provider_event SET subject = 'github.org.?.organization', "
                + "scope_key = 'installation:github.org.?' WHERE delivery_key = 'a-3'");

        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        Claimed other = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(delivery(first)).isEqualTo("a-1");
        assertThat(delivery(other)).isEqualTo("a-3");
        // The second event of the first scope waits until the first ends.
        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();

        assertThat(store.complete(first.id(), first.leaseEpoch())).isTrue();
        assertThat(delivery(StoredEventHandling.claim(store, LEASE).orElseThrow()))
                .isEqualTo("a-2");
    }

    @Test
    void shouldLeaseOnlyTheHeadOfEachScopeWhenClaimersRace() throws Exception {
        for (int index = 0; index < 4; index++) {
            store.store(List.of(arrival("github.?.?.installation", "x-" + index)));
            store.store(List.of(arrival("github.?.?.installation", "y-" + index)));
        }
        jdbc.update("UPDATE provider_event SET subject = 'github.org.?.organization', "
                + "scope_key = 'installation:github.org.?' WHERE delivery_key LIKE 'y-%'");

        int claimers = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Optional<Claimed>>> claims = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(claimers)) {
            for (int index = 0; index < claimers; index++) {
                claims.add(pool.submit(() -> {
                    start.await();
                    return StoredEventHandling.claim(store, LEASE);
                }));
            }
            start.countDown();
            List<String> leased = new ArrayList<>();
            for (Future<Optional<Claimed>> claim : claims) {
                claim.get(30, TimeUnit.SECONDS)
                        .map(ProviderEventStoreIntegrationTest::delivery)
                        .ifPresent(leased::add);
            }
            assertThat(leased).containsExactlyInAnyOrder("x-0", "y-0");
        }
    }

    @Test
    void shouldHoldItsScopeWhileAFailedEventWaitsForItsRetry() {
        store.store(List.of(
                arrival("github.?.?.installation", "r-1"), arrival("github.?.?.installation_repositories", "r-2")));

        Claimed failed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(store.retry(
                        failed.id(), failed.leaseEpoch(), Duration.ofHours(1), ProviderEventStore.RetryKind.UNKNOWN))
                .isTrue();

        assertThat(StoredEventHandling.claim(store, LEASE)).isEmpty();
        jdbc.update("UPDATE provider_event SET available_at = now() WHERE id = ?", failed.id());
        Claimed again = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(again.id()).isEqualTo(failed.id());
        assertThat(again.attempt()).isEqualTo(2);
    }

    @Test
    void shouldRefuseTheOutcomeOfALeaseThatWasTakenBack() {
        store.store(List.of(arrival("github.?.?.installation", "f-1")));
        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        poison.handleFailure(first, badGateway());
        Claimed stale = nextAttempt(first.id());
        assertThat(stale.transientSince()).isNotNull();
        jdbc.update("UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", stale.id());

        assertThat(store.reapExpired(5)).singleElement().satisfies(reaped -> {
            assertThat(reaped.id()).isEqualTo(stale.id());
            assertThat(reaped.dead()).isFalse();
        });
        Claimed current = StoredEventHandling.claim(store, LEASE).orElseThrow();

        assertThat(current.transientSince()).isNull();
        assertThat(store.retry(stale.id(), stale.leaseEpoch(), Duration.ZERO, ProviderEventStore.RetryKind.TRANSIENT))
                .isFalse();
        assertThat(store.complete(stale.id(), stale.leaseEpoch())).isFalse();
        assertThat(store.complete(current.id(), current.leaseEpoch())).isTrue();
    }

    @Test
    void shouldEndAnEventThatUsedItsAttemptsAsADeadLetterWhenItsLeaseExpires() {
        store.store(List.of(
                arrival("github.?.?.installation", "x-1"), arrival("github.?.?.installation_repositories", "x-2")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(delivery(claimed)).isEqualTo("x-1");
        jdbc.update("UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", claimed.id());

        assertThat(store.reapExpired(1))
                .containsExactly(new ProviderEventStore.Reaped(claimed.id(), null, "github.?.?.installation", 1, true));

        assertThat(store.deadLetters(null, 0, 10))
                .filteredOn(dead -> dead.id() == claimed.id())
                .singleElement()
                .satisfies(dead -> assertThat(dead.errorClass()).isEqualTo("LeaseExpired"));
        // The ended event holds its scope no longer.
        assertThat(StoredEventHandling.claim(store, LEASE))
                .hasValueSatisfying(next -> assertThat(delivery(next)).isEqualTo("x-2"));
    }

    @Test
    void shouldReportWhenTheNewestDeadLetterEndedAlsoAfterARestart() {
        store.store(List.of(arrival("github.?.?.installation", "d-1")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        poison.handleFailure(claimed, new PayloadParsingException("invalid"));
        long endedAt = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT CAST(EXTRACT(EPOCH FROM ended_at) AS bigint) FROM provider_event WHERE id = ?",
                Long.class,
                claimed.id()));

        // A new sampler has no memory of the dead letter, as after a restart or on a second server.
        var meters = new SimpleMeterRegistry();
        var sampler = new ProviderEventBacklogSampler(events, meters);
        try {
            sampler.sample();
            assertThat(newestDead(meters, "github")).isEqualTo(endedAt);
            assertThat(newestDead(meters, "gitlab")).isZero();

            store.replay(null, claimed.id(), 42L);
            sampler.sample();
            assertThat(newestDead(meters, "github")).isZero();
        } finally {
            // Micrometer holds the gauge's state by weak reference; the sampler owns that state.
            Reference.reachabilityFence(sampler);
        }
    }

    private static long newestDead(SimpleMeterRegistry meters, String provider) {
        return (long) meters.get(IntegrationCoreMetrics.INTEGRATION_CONSUMER_NEWEST_DEAD_TIMESTAMP_SECONDS)
                .tag("provider", provider)
                .gauge()
                .value();
    }

    @Test
    void shouldRunTheNextEventOfTheScopeWhenAnOutageEndsTheEventBeforeIt() {
        store.store(List.of(
                arrival("github.?.?.installation", "w-1"), arrival("github.?.?.installation_repositories", "w-2")));
        Claimed first = StoredEventHandling.claim(store, LEASE).orElseThrow();
        poison.handleFailure(first, badGateway());
        jdbc.update("""
                UPDATE provider_event
                   SET transient_since = clock_timestamp() - interval '6 hours 1 minute',
                       available_at = clock_timestamp() + interval '1 hour'
                 WHERE id = ?
                """, first.id());
        assertThat(StoredEventHandling.claim(store, LEASE))
                .as("the waiting event holds its scope")
                .isEmpty();

        poison.handleFailure(nextAttempt(first.id()), badGateway());

        assertThat(store.deadLetters(null, 0, 10))
                .extracting(ProviderEventStore.DeadLetter::id)
                .contains(first.id());
        assertThat(StoredEventHandling.claim(store, LEASE))
                .hasValueSatisfying(next -> assertThat(delivery(next)).isEqualTo("w-2"));
    }

    @Test
    void shouldMakeNoAttemptBeforeTheTimeThatTheProviderNamesNotEvenForAReplay() {
        store.store(List.of(arrival("github.?.?.installation", "l-1")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        Instant until = Instant.now().plus(Duration.ofHours(7));

        poison.handleFailure(claimed, new ProviderReply.ThrottleException(until));

        assertThat(store.deadLetters(null, 0, 10))
                .singleElement()
                .satisfies(dead -> assertThat(dead.earliestRetryAt()).isCloseTo(until, within(1, ChronoUnit.MINUTES)));
        assertThat(store.replay(null, claimed.id(), 42L))
                .hasValueSatisfying(
                        dead -> assertThat(dead.earliestRetryAt()).isCloseTo(until, within(1, ChronoUnit.MINUTES)));
        assertThat(StoredEventHandling.claim(store, LEASE))
                .as("the limit still holds")
                .isEmpty();

        Claimed replayed = nextAttempt(claimed.id());
        assertThat(replayed.attempt()).isEqualTo(1);
        assertThat(replayed.transientSince()).isNull();
    }

    @Test
    void shouldReplayADeadLetterWithItsPayloadAndKeepItsCommittedSteps() {
        store.store(List.of(arrival("github.?.?.installation", "p-1")));
        Claimed claimed = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(store.claimStep(claimed.id(), claimed.leaseEpoch(), "handler.github.installation"))
                .isTrue();
        assertThat(store.dead(claimed.id(), claimed.leaseEpoch(), "java.lang.IllegalStateException", Duration.ZERO))
                .isTrue();

        Optional<ProviderEventStore.DeadLetter> replayed = store.replay(null, claimed.id(), 42L);

        assertThat(replayed).hasValueSatisfying(dead -> {
            assertThat(dead.errorClass()).isEqualTo("java.lang.IllegalStateException");
            assertThat(dead.replayedBy()).isEqualTo(42L);
            assertThat(dead.earliestRetryAt()).isNull();
        });
        assertThat(store.replay(null, claimed.id(), 42L)).isEmpty();
        Claimed again = StoredEventHandling.claim(store, LEASE).orElseThrow();
        assertThat(again.id()).isEqualTo(claimed.id());
        assertThat(again.attempt()).isEqualTo(1);
        assertThat(delivery(again)).isEqualTo("p-1");
        assertThat(store.hasStep(again.id(), "handler.github.installation")).isTrue();
        assertThat(store.claimStep(again.id(), again.leaseEpoch(), "handler.github.installation"))
                .isFalse();
    }

    @Test
    void shouldDeleteHandledEventsAfterTheirWindowAndKeepTheOpenOnes() {
        store.store(List.of(arrival("github.?.?.installation", "t-1"), arrival("github.?.?.other", "t-2")));
        jdbc.update("UPDATE provider_event SET scope_key = 'installation:github.?.?.t2' WHERE delivery_key = 't-2'");
        Claimed done = StoredEventHandling.claim(store, LEASE).orElseThrow();
        store.complete(done.id(), done.leaseEpoch());

        Instant later = Instant.now().plus(Duration.ofDays(1));
        assertThat(store.deleteEnded(later, Instant.EPOCH)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isEqualTo(1L);
    }

    private static String delivery(Claimed claimed) {
        String payload = new String(claimed.event().payload(), StandardCharsets.UTF_8);
        return payload.substring(payload.indexOf(":\"") + 2, payload.lastIndexOf('"'));
    }
}
