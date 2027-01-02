package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore.Claimed;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class ProviderEventStoreIntegrationTest extends BaseIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(5);

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventRepository events;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
        // The sampler of the backlog chooses its own organizations. Every other call stands in for a server's worker.
        store = fixtureSql.asCaller(store);
        workspaces = fixtureSql.asCaller(workspaces);
        poison = fixtureSql.asCaller(poison);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,github", "GITLAB,gitlab", "SLACK,slack", "OUTLINE,outline", "FIGMA,figma"})
    void shouldFindExistingLowercaseRowsByKindAndKeepTheDeliveryKeyUnique(IntegrationKind kind, String stored) {
        assertThat(kind.path()).isEqualTo(stored);
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("kind-test"))
                .getId());
        OrganizationJobs.workspace(workspaceId).run(() -> {
            String subject = stored + ".acme.repo.issues";
            fixtureRows.update("""
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                VALUES (?, ?, ?, 'legacy', 'same', '{}'::bytea, 'QUEUED', 0, 0, 0)
                """, workspaceId, stored, subject);
            assertThat(store.store(List.of(new Arrival(
                            workspaceId,
                            kind,
                            subject,
                            "same",
                            false,
                            ProviderEvents.details(),
                            "{}".getBytes(StandardCharsets.UTF_8)))))
                    .isZero();
            fixtureRows.update(
                    "UPDATE provider_event SET state = 'DEAD', error_class = 'failure', ended_at = now() WHERE workspace_id = ?",
                    workspaceId);
            assertThat(store.failedEvents(workspaceId, false, 0, 1))
                    .extracting(ProviderEventStore.FailedEvent::provider)
                    .containsExactly(kind);
        });
    }

    /** The session learns later than the inbox that a message gets no answer. The first reason stays. */
    @Test
    void shouldAddALaterReasonOnlyToAHandledEventWithoutOne() {
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("later-reason"))
                .getId());
        OrganizationJobs.workspace(workspaceId).run(() -> {
            String subject = "github.acme.repo.issue_comment";
            for (var delivery : List.of("handled", "linked", "waiting"))
                store.store(List.of(arrival(workspaceId, subject, delivery)));
            fixtureRows.update("""
                UPDATE provider_event SET state = 'DONE', ended_at = now(),
                  unanswered = CASE delivery_key WHEN 'linked' THEN 'NOT_LINKED' END
                WHERE workspace_id = ? AND delivery_key <> 'waiting'
                """, workspaceId);
            var ids = fixtureRows.queryForList(
                    "SELECT id FROM provider_event WHERE workspace_id = ? ORDER BY delivery_key",
                    Long.class,
                    workspaceId);
            var counted = new SimpleMeterRegistry();
            var messages = new StoredUnanswered(
                    events, new ProviderEventMetrics(counted, Clock.systemUTC(), EventTraceContexts.subjects()));
            var caller = fixtureSql.asCaller(transactions);

            for (var id : ids) {
                long event = Objects.requireNonNull(id);
                for (int repeat = 0; repeat < 2; repeat++)
                    caller.executeWithoutResult(_ -> messages.record(workspaceId, event, Unanswered.TOOL_UNREACHABLE));
            }

            assertThat(fixtureRows.queryForList(
                            "SELECT unanswered FROM provider_event WHERE workspace_id = ? ORDER BY delivery_key",
                            String.class,
                            workspaceId))
                    .containsExactly("TOOL_UNREACHABLE", "NOT_LINKED", null);
            assertThat(counted.get(InboxMetricNames.EVENT_UNANSWERED).counters())
                    .singleElement()
                    .satisfies(counter -> {
                        assertThat(counter.getId().getTag("reason")).isEqualTo("tool_unreachable");
                        assertThat(counter.count()).isOne();
                    });
        });
    }

    @Test
    void shouldRefuseAProviderThatIsNoIntegrationKind() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "valid")));
            assertThatThrownBy(() -> fixtureRows.update(
                            "UPDATE provider_event SET provider = 'unknown' WHERE delivery_key = 'valid'"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_provider_event_provider");
        });
    }

    private Optional<Claimed> claim() {
        return StoredEventHandling.claim(store, resolver, LEASE);
    }

    private static Arrival arrival(String subject, String delivery) {
        return arrival(null, subject, delivery);
    }

    private static Arrival arrival(@Nullable Long workspaceId, String subject, String delivery) {
        return new Arrival(
                workspaceId,
                IntegrationKind.GITHUB,
                subject,
                delivery,
                false,
                ProviderEvents.details(),
                ("{\"delivery\":\"" + delivery + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    @Autowired
    private ProviderEventErrorHandler poison;

    private Claimed nextAttempt(long id) {
        assertThat(fixtureRows.update(
                        "UPDATE provider_event SET available_at = clock_timestamp() WHERE id = ? AND state = 'QUEUED'",
                        id))
                .isOne();
        Claimed next = claim().orElseThrow();
        assertThat(next.id()).isEqualTo(id);
        return next;
    }

    @Test
    void shouldClaimOnlyARemovalNoticeOfAPausedWorkspace() {
        Workspace initial = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-claim"));

        OrganizationJobs.workspace(initial.getId()).run(() -> {
            Workspace workspace = initial; // The rename has the subject scope of the notice, and is older.
            long rename =
                    StoredEventHandling.stored(store, jdbc, workspace.getId(), "slack.T1.workspace.channel_rename");
            long notice = removalNotice(workspace);
            workspace.suspend();
            workspace = workspaces.save(workspace);

            Claimed removal = claim().orElseThrow();
            assertThat(removal.id()).isEqualTo(notice);
            assertThat(store.claimStep(notice, removal.leaseEpoch(), "slack.removal"))
                    .isTrue();
            assertThat(claim()).isEmpty();

            workspace.resume();
            workspaces.save(workspace);
            assertThat(claim()).get().extracting(Claimed::id).isEqualTo(rename);
        });
    }

    /** An earlier version gave a removal notice the scope of its subject, so the claim does not know it as a notice. */
    @Test
    void shouldKeepARemovalNoticeOfAnEarlierVersionForItsOwnWorkspaceUntilTheResume() {
        Workspace paused = workspaces.save(WorkspaceTestFixtures.activeWorkspace("earlier-paused"));
        Workspace active = workspaces.save(WorkspaceTestFixtures.activeWorkspace("earlier-active"));
        var initial = paused;
        long waiting = OrganizationJobs.workspace(initial.getId()).call(() -> removalNoticeOfAnEarlierVersion(initial));
        long due = OrganizationJobs.workspace(active.getId()).call(() -> removalNoticeOfAnEarlierVersion(active));
        paused.suspend();
        paused = workspaces.save(paused);

        assertThat(claim()).get().extracting(Claimed::id, Claimed::workspaceId).containsExactly(due, active.getId());
        assertThat(claim()).isEmpty();

        paused.resume();
        workspaces.save(paused);
        assertThat(claim())
                .get()
                .extracting(Claimed::id, Claimed::workspaceId)
                .containsExactly(waiting, paused.getId());
    }

    private long removalNoticeOfAnEarlierVersion(Workspace workspace) {
        long notice = removalNotice(workspace);
        String scope = workspace.getId() + ":slack.T1.workspace";
        assertThat(fixtureRows.update("UPDATE provider_event SET scope_key = ? WHERE id = ?", scope, notice))
                .isOne();
        return notice;
    }

    private long removalNotice(Workspace workspace) {
        store.store(List.of(new Arrival(
                workspace.getId(),
                IntegrationKind.SLACK,
                "slack.T1.workspace.app_uninstalled",
                "notice",
                true,
                ProviderEvents.details(),
                new byte[0])));
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = 'notice'",
                Long.class,
                workspace.getId()));
    }

    private static Throwable badGateway() {
        return WebClientResponseException.create(
                502, "Bad Gateway", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    /** What a GraphQL read ends with after GitLab answered each of its attempts with an outage. */
    private static Throwable exhaustedGraphQlRead() {
        var gitlab = GitLabCallsFixture.answeredBy(
                1L,
                "https://gitlab.example.com",
                "fixture-token",
                request ->
                        Mono.just(ClientResponse.create(HttpStatus.BAD_GATEWAY).build()));
        return catchThrowable(() -> gitlab.ofWorkspace(1L)
                .graphQl(Duration.ofSeconds(5))
                .document("query Probe { currentUser { id } }")
                .execute()
                .block());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void keepsRetryingUntilTheFirstTransientFailureIsSixHoursOld(boolean gitLab) {
        OrganizationJobs.noWorkspace().run(() -> {
            Throwable failure = gitLab ? exhaustedGraphQlRead() : badGateway();
            if (gitLab) assertThat(failure).hasCauseInstanceOf(RuntimeException.class);
            store.store(List.of(arrival("github.?.?.installation", "outage")));
            fixtureRows.update(
                    "UPDATE provider_event SET received_at = clock_timestamp() - interval '1 day' WHERE delivery_key = 'outage'");
            Claimed first = claim().orElseThrow();
            long id = first.id();
            poison.handleFailure(first, failure);
            Claimed second = nextAttempt(id);
            assertThat(second.transientSince()).isNotNull();
            poison.handleFailure(second, failure);
            Claimed third = nextAttempt(id);
            assertThat(third.transientSince()).isEqualTo(second.transientSince());
            assertThat(third.failures()).isZero();
            poison.handleFailure(third, failure);
            fixtureRows.update(
                    "UPDATE provider_event SET transient_since = clock_timestamp() - interval '6 hours 1 minute' WHERE id = ?",
                    id);
            poison.handleFailure(nextAttempt(id), failure);
            assertThat(fixtureRows.queryForObject(
                            "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                    .isEqualTo((gitLab ? Objects.requireNonNull(failure.getCause()) : failure)
                            .getClass()
                            .getName());
            assertThat(store.replay(null, id, 42L)).isPresent();
            Claimed replay = claim().orElseThrow();
            assertThat(replay.transientSince()).isNull();
            assertThat(replay.event().payload()).containsExactly(first.event().payload());
        });
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void endsPersistentContentionAndReleasesTheNextEventInTheScope(boolean writeFence) {
        OrganizationJobs.noWorkspace().run(() -> {
            Throwable failure = writeFence
                    ? new ProviderEventBusyException(ProviderEventBusyException.Reason.ERASURE)
                    : new IllegalStateException("lock", new SQLException("busy", "55P03"));
            store.store(
                    List.of(arrival("github.?.?.installation", "blocked"), arrival("github.?.?.installation", "next")));
            Claimed first = claim().orElseThrow();
            fixtureRows.update(
                    "UPDATE provider_event SET received_at = now() - interval '20 minutes' WHERE id = ?", first.id());
            assertThat(poison.handleFailure(first, failure)).isTrue();
            assertThat(lockStart(first.id())).isNotNull();
            assertThat(oldestLockWait()).isLessThan(900);
            fixtureRows.update("""
                UPDATE provider_event SET lock_wait_started_at = now() - interval '16 minutes',
                    available_at = now() + interval '1 minute' WHERE id = ?
                """, first.id());
            Instant blockedSince = Objects.requireNonNull(lockStart(first.id()));
            assertThat(oldestLockWait()).isGreaterThanOrEqualTo(960);
            Claimed retry = nextAttempt(first.id());
            assertThat(oldestLockWait()).isGreaterThanOrEqualTo(960);
            assertThat(poison.handleFailure(retry, failure)).isTrue();
            assertThat(lockStart(first.id())).isEqualTo(blockedSince);
            fixtureRows.update("""
                UPDATE provider_event SET transient_since = clock_timestamp() - interval '6 hours 1 minute',
                    available_at = clock_timestamp() WHERE id = ?
                """, first.id());
            Claimed again = claim().orElseThrow();
            assertThat(again.id()).isEqualTo(first.id());
            assertThat(again.failures()).isZero();
            assertThat(poison.handleFailure(again, failure)).isFalse();
            assertThat(lockStart(first.id())).isNull();
            assertThat(oldestLockWait()).isZero();
            assertThat(fixtureRows.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ?", String.class, first.id()))
                    .isEqualTo("DEAD");
            assertThat(delivery(claim().orElseThrow())).isEqualTo("next");
            assertThat(store.replay(null, first.id(), 42L)).isPresent();
        });
    }

    private @Nullable Instant lockStart(long id) {
        return fixtureRows.queryForObject(
                "SELECT lock_wait_started_at FROM provider_event WHERE id = ?",
                (rs, row) -> {
                    var value = rs.getTimestamp(1);
                    return value == null ? null : value.toInstant();
                },
                id);
    }

    private double oldestLockWait() {
        return oldest(InboxMetricNames.OLDEST_LOCK_WAIT_SECONDS);
    }

    private double oldest(String gauge) {
        return oldest(gauge, IntegrationKind.GITHUB);
    }

    private double oldest(String gauge, IntegrationKind provider) {
        var meters = new SimpleMeterRegistry();
        var gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
        new ProviderEventBacklogSampler(
                events, gauges, TestTool.tools(), StoredEventHandling.organizations(fixtureSql.first()));
        gauges.sample();
        return meters.get(gauge)
                .tag("provider", provider.name().toLowerCase(Locale.ROOT))
                .gauge()
                .value();
    }

    @UnboundEntryPoint
    @Test
    void shouldCountAnEventAsDueAndNotBehindALockOnceItsWorkspaceIsPausedBeforeTheNextClaim() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-lock-wait"));
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            long id = StoredEventHandling.stored(store, jdbc, workspace.getId(), "github.acme.repo.issues");
            assertThat(poison.handleFailure(claim().orElseThrow(), new CannotAcquireLockException("busy")))
                    .isTrue();
            fixtureRows.update("""
                UPDATE provider_event SET lock_wait_started_at = now() - interval '16 minutes',
                    received_at = now() - interval '20 minutes', available_at = now() WHERE id = ?
                """, id);
            assertThat(oldestLockWait()).isGreaterThanOrEqualTo(960);
            assertThat(oldest(InboxMetricNames.OLDEST_DUE_SECONDS)).isZero();

            workspace.suspend();
            workspaces.save(workspace);

            assertThat(claim()).isEmpty();
            assertThat(oldestLockWait()).isZero();
            assertThat(oldest(InboxMetricNames.OLDEST_DUE_SECONDS)).isGreaterThanOrEqualTo(1200);
        });
    }

    @UnboundEntryPoint
    @Test
    void shouldCountARemovalNoticeOfAPausedWorkspaceBehindItsLock() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-notice-lock"));
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            long notice = removalNotice(workspace);
            workspace.suspend();
            workspaces.save(workspace);
            assertThat(poison.handleFailure(claim().orElseThrow(), new CannotAcquireLockException("busy")))
                    .isTrue();
            fixtureRows.update("""
                UPDATE provider_event SET lock_wait_started_at = now() - interval '16 minutes',
                    received_at = now() - interval '20 minutes', available_at = now() WHERE id = ?
                """, notice);

            assertThat(oldest(InboxMetricNames.OLDEST_LOCK_WAIT_SECONDS, IntegrationKind.SLACK))
                    .isGreaterThanOrEqualTo(960);
            assertThat(oldest(InboxMetricNames.OLDEST_DUE_SECONDS, IntegrationKind.SLACK))
                    .isZero();
        });
    }

    /** A server that stops gives the notice back, and the notice still waits for the same lock. */
    @Test
    void shouldKeepTheLockWaitOfARemovalNoticeThatGoesBackInAPausedWorkspace() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-notice-back"));
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            long notice = removalNotice(workspace);
            workspace.suspend();
            workspaces.save(workspace);
            assertThat(poison.handleFailure(claim().orElseThrow(), new CannotAcquireLockException("busy")))
                    .isTrue();
            Instant start = lockStart(notice);
            assertThat(start).isNotNull();

            Claimed again = nextAttempt(notice);
            assertThat(store.release(again.id(), again.leaseEpoch())).isTrue();

            assertThat(lockStart(notice)).isEqualTo(start);
        });
    }

    @Test
    void shouldEndOnlyTheRemovalNoticeOfAPausedWorkspace() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-end"));
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            store.store(List.of(arrival(workspace.getId(), "github.org.?.organization", "paused-end")));
            Claimed event = claim().orElseThrow();
            removalNotice(workspace);
            workspace.suspend();
            workspaces.save(workspace);
            Claimed notice = claim().orElseThrow();

            assertThat(store.complete(event.id(), event.leaseEpoch())).isFalse();
            assertThat(store.complete(notice.id(), notice.leaseEpoch())).isTrue();

            assertThat(store.release(event.id(), event.leaseEpoch())).isTrue();
        });
    }

    @Test
    void shouldKeepNoRetryWindowWhenTheHandlerIsInterruptedByAPause() {
        Workspace initial = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-window"));

        OrganizationJobs.workspace(initial.getId()).run(() -> {
            Workspace workspace = initial;
            store.store(List.of(arrival(workspace.getId(), "github.org.?.organization", "paused-window")));
            Claimed interrupted = claim().orElseThrow();
            workspace.suspend();
            workspace = workspaces.saveAndFlush(workspace);

            poison.handleFailure(interrupted, new ConnectionEndedException(Objects.requireNonNull(workspace.getId())));
            workspace.resume();
            workspace = workspaces.saveAndFlush(workspace);

            Claimed resumed = nextAttempt(interrupted.id());
            assertThat(resumed.transientSince()).isNull();
            assertThat(resumed.failures()).isZero();
            poison.handleFailure(resumed, new ConnectionEndedException(Objects.requireNonNull(workspace.getId())));

            Claimed withOpenWindow = nextAttempt(interrupted.id());
            assertThat(withOpenWindow.transientSince()).isNotNull();
            workspace.suspend();
            workspace = workspaces.saveAndFlush(workspace);
            poison.handleFailure(
                    withOpenWindow, new ConnectionEndedException(Objects.requireNonNull(workspace.getId())));
            workspace.resume();
            workspaces.saveAndFlush(workspace);
            assertThat(nextAttempt(interrupted.id()).transientSince()).isNull();
        });
    }

    @UnboundEntryPoint
    @Test
    void aProviderWaitReplacesTheLockWait() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "rate-limited")));
            Claimed first = claim().orElseThrow();
            fixtureRows.update(
                    "UPDATE provider_event SET received_at = now() - interval '20 minutes' WHERE id = ?", first.id());
            assertThat(poison.handleFailure(first, new CannotAcquireLockException("busy")))
                    .isTrue();
            Claimed second = nextAttempt(first.id());
            assertThat(store.retry(
                            second.id(),
                            second.leaseEpoch(),
                            Duration.ofHours(1),
                            ProviderEventStore.RetryKind.TRANSIENT))
                    .isTrue();
            assertThat(lockStart(first.id())).isNull();
            assertThat(oldestLockWait()).isZero();
            Claimed third = nextAttempt(first.id());
            assertThat(poison.handleFailure(third, new CannotAcquireLockException("busy")))
                    .isTrue();
            assertThat(lockStart(first.id())).isNotNull();
            assertThat(oldestLockWait()).isLessThan(900);
        });
    }

    @Test
    void unknownFailureStillEndsAtTheAttemptLimit() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "unknown")));
            Claimed claimed = claim().orElseThrow();
            long id = claimed.id();
            for (int attempt = 1; attempt < 10; attempt++) {
                poison.handleFailure(claimed, new IllegalStateException());
                claimed = nextAttempt(id);
                assertThat(claimed.failures()).isEqualTo(attempt);
            }
            poison.handleFailure(claimed, new IllegalStateException());
            assertThat(fixtureRows.queryForObject(
                            "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                    .isEqualTo(IllegalStateException.class.getName());
        });
    }

    @Test
    void contentionStartsTheWindowAndUnknownFailureResetsIt() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "busy")));
            Claimed first = claim().orElseThrow();
            long id = first.id();
            poison.handleFailure(first, new CannotAcquireLockException("busy"));
            Claimed second = nextAttempt(id);
            assertThat(second.transientSince()).isNotNull();
            poison.handleFailure(second, badGateway());
            Claimed third = nextAttempt(id);
            assertThat(third.transientSince()).isNotNull();
            poison.handleFailure(third, new ProviderEventBusyException(ProviderEventBusyException.Reason.LEASE_ROW));
            Claimed fourth = nextAttempt(id);
            assertThat(fourth.transientSince()).isEqualTo(third.transientSince());
            poison.handleFailure(fourth, new IllegalStateException());
            Claimed fifth = nextAttempt(id);
            assertThat(fifth.transientSince()).isNull();
            assertThat(fifth.failures()).isOne();
            poison.handleFailure(fifth, new PayloadParsingException("invalid"));
            assertThat(fixtureRows.queryForObject(
                            "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                    .isEqualTo(PayloadParsingException.class.getName());
        });
    }

    @Test
    void leavesAnEventTypeOfALaterReleaseQueuedWithoutBlockingOtherProviders() {
        OrganizationJobs.noWorkspace().run(() -> {
            var version = new Arrival(
                    null,
                    IntegrationKind.FIGMA,
                    "figma.later.event",
                    "version",
                    false,
                    ProviderEvents.details(),
                    new byte[0]);
            store.store(List.of(version, arrival("github.?.?.installation", "installation")));
            // The later release knew the type when it stored the event. This release cannot read the subject.
            fixtureRows.update("UPDATE provider_event SET handler_key = 'figma.later' WHERE delivery_key = 'version'");

            assertThat(claim()).map(ProviderEventStoreIntegrationTest::delivery).contains("installation");
            assertThat(claim()).isEmpty();
            assertThat(fixtureRows.queryForObject(
                            "SELECT state FROM provider_event WHERE delivery_key = 'version' AND attempt = 0",
                            String.class))
                    .isEqualTo("QUEUED");
        });
    }

    @Test
    void shouldClaimNoEventWhileAMigrationRunsAndClaimItOnceTheMigrationEnds() throws Exception {
        assertThat(store.store(List.of(arrival("github.?.?.installation", "barrier"))))
                .isEqualTo(1);

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(claim()).isEmpty();
        }

        assertThat(claim()).map(ProviderEventStoreIntegrationTest::delivery).contains("barrier");
    }

    @Test
    void shouldRefuseANewEventLeaseOfAnyStatementShapeWhileAMigrationRuns() throws Exception {
        OrganizationJobs.noWorkspace().call(() -> {
            store.store(List.of(arrival("github.?.?.installation", "shape")));

            try (var _ = RunningMigration.start(dataSource)) {
                assertThatThrownBy(() -> fixtureRows.update(
                                "UPDATE provider_event e SET state = 'LEASED', attempt = e.attempt + 1,"
                                        + " lease_epoch = (e.lease_epoch + 1),"
                                        + " leased_until = clock_timestamp() + interval '1 minute'"
                                        + " WHERE e.delivery_key = 'shape'"))
                        .hasMessageContaining("takes no new lease");
                // A lease at the same epoch is still a new lease.
                assertThatThrownBy(() -> fixtureRows.update("UPDATE provider_event SET state = 'LEASED',"
                                + " leased_until = clock_timestamp() + interval '1 minute'"
                                + " WHERE delivery_key = 'shape' AND state = 'QUEUED'"))
                        .hasMessageContaining("takes no new lease");
                assertThat(fixtureRows.queryForObject(
                                "SELECT state FROM provider_event WHERE delivery_key = 'shape'", String.class))
                        .isEqualTo("QUEUED");
            }
            assertThat(claim()).map(ProviderEventStoreIntegrationTest::delivery).contains("shape");
            return null;
        });
    }

    @Test
    void shouldLetAnEventClaimedBeforeAMigrationRenewAndCompleteWhileTheMigrationRuns() throws Exception {
        OrganizationJobs.noWorkspace().call(() -> {
            store.store(List.of(arrival("github.?.?.installation", "in-flight")));
            Claimed claimed = claim().orElseThrow();

            try (var _ = RunningMigration.start(dataSource)) {
                assertThat(store.renew(claimed.id(), claimed.leaseEpoch(), LEASE))
                        .isTrue();
                assertThat(store.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
            }
            return null;
        });
    }

    @Test
    void shouldStoreADeliveryOnceWhenTheProviderSendsItAgain() {
        assertThat(store.store(List.of(arrival("github.?.?.installation", "d-1"))))
                .isEqualTo(1);
        assertThat(store.store(List.of(arrival("github.?.?.installation", "d-1"))))
                .isZero();

        Claimed claimed = claim().orElseThrow();
        assertThat(claimed.workspaceId()).isNull();
        assertThat(claimed.event().subject()).isEqualTo("github.?.?.installation");
        assertThat(new String(claimed.event().payload(), StandardCharsets.UTF_8))
                .contains("d-1");
        assertThat(claimed.attempt()).isEqualTo(1);
        assertThat(claim()).isEmpty();
    }

    @Test
    void shouldEmptyThePayloadOnlyOfAHandledEventAndStillKnowItsDelivery() {
        Long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("payload-test"))
                .getId();
        OrganizationJobs.workspace(workspaceId).run(() -> {
            var handled = arrival(workspaceId, "github.org.handled.issues", "handled");
            store.store(List.of(
                    handled,
                    arrival(workspaceId, "github.org.failed.issues", "failed"),
                    arrival(workspaceId, "github.org.waiting.issues", "waiting")));
            Claimed done = claim().orElseThrow();
            Claimed dead = claim().orElseThrow();
            Claimed retried = claim().orElseThrow();

            assertThat(store.complete(done.id(), done.leaseEpoch())).isTrue();
            assertThat(store.dead(dead.id(), dead.leaseEpoch(), "java.lang.IllegalStateException", Duration.ZERO))
                    .isTrue();
            assertThat(store.retry(
                            retried.id(), retried.leaseEpoch(), Duration.ZERO, ProviderEventStore.RetryKind.UNKNOWN))
                    .isTrue();

            assertThat(store.store(List.of(handled))).as("a repeated delivery").isZero();
            assertThat(fixtureRows.query(
                            "SELECT delivery_key || ' ' || state || ' ' || convert_from(payload, 'UTF8') FROM provider_event",
                            (row, line) -> row.getString(1)))
                    .containsExactlyInAnyOrder(
                            "handled DONE ",
                            "failed DEAD {\"delivery\":\"failed\"}",
                            "waiting QUEUED {\"delivery\":\"waiting\"}");
        });
    }

    @Test
    void shouldSerializeEveryInstallationControlEventEvenWhenItsSubjectNamesAnOrganization() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(
                    arrival("github.?.?.installation", "global-install"),
                    arrival("github.?.?.installation_repositories", "global-repositories"),
                    arrival("github.?.?.installation_target", "global-target")));

            Claimed first = claim().orElseThrow();
            assertThat(claim()).isEmpty();
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(DISTINCT scope_key) FROM provider_event WHERE delivery_key LIKE ?",
                            Integer.class,
                            "global-%"))
                    .isEqualTo(1);
            assertThat(store.complete(first.id(), first.leaseEpoch())).isTrue();
            assertThat(claim()).isPresent();
        });
    }

    @Test
    void shouldKeepTheOrderOfAScopeAndRunOtherScopesBesideIt() {
        // Only an installation event has no workspace, and all of those share one scope.
        Long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("scope-test"))
                .getId();
        store.store(List.of(
                arrival("github.?.?.installation", "a-1"),
                arrival("github.?.?.installation_repositories", "a-2"),
                arrival(workspaceId, "github.org.?.organization", "a-3")));

        Claimed first = claim().orElseThrow();
        Claimed other = claim().orElseThrow();
        assertThat(delivery(first)).isEqualTo("a-1");
        assertThat(delivery(other)).isEqualTo("a-3");
        // The second event of the first scope waits until the first ends.
        assertThat(claim()).isEmpty();

        assertThat(InboxOwners.scope(other.workspaceId()).call(() -> store.complete(first.id(), first.leaseEpoch())))
                .isFalse();
        assertThat(InboxOwners.scope(first.workspaceId()).call(() -> store.complete(first.id(), first.leaseEpoch())))
                .isTrue();
        assertThat(delivery(claim().orElseThrow())).isEqualTo("a-2");
    }

    @Test
    void shouldLeaseOnlyTheHeadOfEachScopeWhenClaimersRace() throws Exception {
        // Only an installation event has no workspace, and all of those share one scope.
        Long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("scope-test"))
                .getId();
        for (int index = 0; index < 4; index++) {
            store.store(List.of(arrival("github.?.?.installation", "x-" + index)));
            store.store(List.of(arrival(workspaceId, "github.org.?.organization", "y-" + index)));
        }

        int claimers = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Optional<Claimed>>> claims = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(claimers)) {
            for (int index = 0; index < claimers; index++) {
                claims.add(pool.submit(OrganizationJobs.captureCall(() -> {
                    start.await();
                    return claim();
                })));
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
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(
                    arrival("github.?.?.installation", "r-1"), arrival("github.?.?.installation_repositories", "r-2")));

            Claimed failed = claim().orElseThrow();
            assertThat(store.retry(
                            failed.id(),
                            failed.leaseEpoch(),
                            Duration.ofHours(1),
                            ProviderEventStore.RetryKind.UNKNOWN))
                    .isTrue();

            assertThat(claim()).isEmpty();
            fixtureRows.update("UPDATE provider_event SET available_at = now() WHERE id = ?", failed.id());
            Claimed again = claim().orElseThrow();
            assertThat(again.id()).isEqualTo(failed.id());
            assertThat(again.attempt()).isEqualTo(2);
        });
    }

    @Test
    void shouldRefuseTheOutcomeOfALeaseThatWasTakenBack() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "f-1")));
            Claimed first = claim().orElseThrow();
            poison.handleFailure(first, badGateway());
            Claimed stale = nextAttempt(first.id());
            assertThat(stale.transientSince()).isNotNull();
            fixtureRows.update(
                    "UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", stale.id());

            assertThat(store.reapExpired(5)).singleElement().satisfies(reaped -> {
                assertThat(reaped.id()).isEqualTo(stale.id());
                assertThat(reaped.dead()).isFalse();
            });
            Claimed current = claim().orElseThrow();

            assertThat(current.transientSince()).isNull();
            assertThat(store.retry(
                            stale.id(), stale.leaseEpoch(), Duration.ZERO, ProviderEventStore.RetryKind.TRANSIENT))
                    .isFalse();
            assertThat(store.complete(stale.id(), stale.leaseEpoch())).isFalse();
            assertThat(store.complete(current.id(), current.leaseEpoch())).isTrue();
        });
    }

    @Test
    void shouldEndAnEventThatUsedItsAttemptsAsAFailedEventWhenItsLeaseExpires() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(
                    arrival("github.?.?.installation", "x-1"), arrival("github.?.?.installation_repositories", "x-2")));
            Claimed claimed = claim().orElseThrow();
            assertThat(delivery(claimed)).isEqualTo("x-1");
            fixtureRows.update(
                    "UPDATE provider_event SET leased_until = now() - interval '1 second' WHERE id = ?", claimed.id());

            assertThat(store.reapExpired(1))
                    .containsExactly(
                            new ProviderEventStore.Reaped(claimed.id(), null, "github.?.?.installation", 1, true));

            assertThat(store.failedEvents(null, false, 0, 10))
                    .filteredOn(dead -> dead.id() == claimed.id())
                    .singleElement()
                    .satisfies(dead -> assertThat(dead.errorClass()).isEqualTo("LeaseExpired"));
            // The ended event holds its scope no longer.
            assertThat(claim())
                    .hasValueSatisfying(next -> assertThat(delivery(next)).isEqualTo("x-2"));
        });
    }

    @UnboundEntryPoint
    @Test
    void shouldReportWhenTheNewestFailedEventEndedAlsoAfterARestart() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "d-1")));
            Claimed claimed = claim().orElseThrow();
            poison.handleFailure(claimed, new PayloadParsingException("invalid"));
            long endedAt = Objects.requireNonNull(fixtureRows.queryForObject(
                    "SELECT CAST(EXTRACT(EPOCH FROM ended_at) AS bigint) FROM provider_event WHERE id = ?",
                    Long.class,
                    claimed.id()));

            // New gauges have no memory of the failed event, as after a restart or on a second server.
            var meters = new SimpleMeterRegistry();
            var gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
            new ProviderEventBacklogSampler(
                    events, gauges, TestTool.tools(), StoredEventHandling.organizations(fixtureSql.first()));
            gauges.sample();
            assertThat(newestFailed(meters, "github")).isEqualTo(endedAt);
            assertThat(newestFailed(meters, "gitlab")).isZero();

            store.replay(null, claimed.id(), 42L);
            gauges.sample();
            assertThat(newestFailed(meters, "github")).isZero();
        });
    }

    private static long newestFailed(SimpleMeterRegistry meters, String provider) {
        return (long) meters.get(InboxMetricNames.NEWEST_FAILED_TIMESTAMP_SECONDS)
                .tag("provider", provider)
                .gauge()
                .value();
    }

    @Test
    void shouldRunTheNextEventOfTheScopeWhenAnOutageEndsTheEventBeforeIt() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(
                    arrival("github.?.?.installation", "w-1"), arrival("github.?.?.installation_repositories", "w-2")));
            Claimed first = claim().orElseThrow();
            poison.handleFailure(first, badGateway());
            fixtureRows.update("""
                UPDATE provider_event
                   SET transient_since = clock_timestamp() - interval '6 hours 1 minute',
                       available_at = clock_timestamp() + interval '1 hour'
                 WHERE id = ?
                """, first.id());
            assertThat(claim()).as("the waiting event holds its scope").isEmpty();

            poison.handleFailure(nextAttempt(first.id()), badGateway());

            assertThat(store.failedEvents(null, false, 0, 10))
                    .extracting(ProviderEventStore.FailedEvent::id)
                    .contains(first.id());
            assertThat(claim())
                    .hasValueSatisfying(next -> assertThat(delivery(next)).isEqualTo("w-2"));
        });
    }

    @Test
    void shouldMakeNoAttemptBeforeTheTimeThatTheProviderNamesNotEvenForAReplay() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "l-1")));
            Claimed claimed = claim().orElseThrow();
            Instant until = Instant.now().plus(Duration.ofHours(7));

            poison.handleFailure(claimed, new ProviderReply.ThrottleException(until));

            assertThat(store.failedEvents(null, false, 0, 10))
                    .singleElement()
                    .satisfies(
                            dead -> assertThat(dead.earliestRetryAt()).isCloseTo(until, within(1, ChronoUnit.MINUTES)));
            assertThat(store.replay(null, claimed.id(), 42L))
                    .hasValueSatisfying(
                            dead -> assertThat(dead.earliestRetryAt()).isCloseTo(until, within(1, ChronoUnit.MINUTES)));
            assertThat(claim()).as("the limit still holds").isEmpty();

            Claimed replayed = nextAttempt(claimed.id());
            assertThat(replayed.attempt()).isEqualTo(1);
            assertThat(replayed.transientSince()).isNull();
        });
    }

    @Test
    void shouldReplayAFailedEventWithItsPayloadAndKeepItsCommittedSteps() {
        OrganizationJobs.noWorkspace().run(() -> {
            store.store(List.of(arrival("github.?.?.installation", "p-1")));
            Claimed claimed = claim().orElseThrow();
            assertThat(store.claimStep(claimed.id(), claimed.leaseEpoch(), "handler.github.installation"))
                    .isTrue();
            assertThat(store.dead(claimed.id(), claimed.leaseEpoch(), "java.lang.IllegalStateException", Duration.ZERO))
                    .isTrue();

            Optional<ProviderEventStore.FailedEvent> replayed = store.replay(null, claimed.id(), 42L);

            assertThat(replayed).hasValueSatisfying(dead -> {
                assertThat(dead.errorClass()).isEqualTo("java.lang.IllegalStateException");
                assertThat(dead.replayedBy()).isEqualTo(42L);
                assertThat(dead.earliestRetryAt()).isNull();
            });
            assertThat(store.replay(null, claimed.id(), 42L)).isEmpty();
            Claimed again = claim().orElseThrow();
            assertThat(again.id()).isEqualTo(claimed.id());
            assertThat(again.attempt()).isEqualTo(1);
            assertThat(delivery(again)).isEqualTo("p-1");
            assertThat(store.hasStep(again.id(), "handler.github.installation")).isTrue();
            assertThat(store.claimStep(again.id(), again.leaseEpoch(), "handler.github.installation"))
                    .isFalse();
        });
    }

    @Test
    void shouldDeleteHandledEventsAfterTheirWindowAndKeepTheOpenOnes() {
        store.store(List.of(arrival("github.?.?.installation", "t-1"), arrival("github.?.?.other", "t-2")));
        OrganizationJobs.noWorkspace().run(() -> {
            fixtureRows.update(
                    "UPDATE provider_event SET scope_key = 'installation:github.?.?.t2' WHERE delivery_key = 't-2'");
            Claimed done = claim().orElseThrow();
            store.complete(done.id(), done.leaseEpoch());
        });
        Instant later = Instant.now().plus(Duration.ofDays(1));
        assertThat(store.deleteEnded(later, Instant.EPOCH)).isEqualTo(1);
        assertThat(OrganizationJobs.noWorkspace()
                        .call(() -> fixtureRows.queryForObject("SELECT count(*) FROM provider_event", Long.class)))
                .isEqualTo(1L);
    }

    private static String delivery(Claimed claimed) {
        String payload = new String(claimed.event().payload(), StandardCharsets.UTF_8);
        return payload.substring(payload.indexOf(":\"") + 2, payload.lastIndexOf('"'));
    }
}
