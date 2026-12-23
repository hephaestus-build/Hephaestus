package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRecorder;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class ProviderEventContentionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private Clock clock;

    @Autowired
    private PersonDataCopyFence copyFence;

    private enum Hold {
        RENEWAL,
        EVENT,
        WORKSPACE
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,true,RENEWAL",
        "GITHUB,true,EVENT",
        "GITHUB,true,WORKSPACE",
        "GITHUB,false,RENEWAL",
        "GITHUB,false,EVENT",
        "GITLAB,true,RENEWAL",
        "GITLAB,true,EVENT",
        "GITLAB,true,WORKSPACE",
        "GITLAB,false,RENEWAL",
        "GITLAB,false,EVENT",
        "SLACK,true,RENEWAL",
        "SLACK,true,EVENT",
        "SLACK,true,WORKSPACE",
        "SLACK,false,RENEWAL",
        "SLACK,false,EVENT",
        "OUTLINE,true,RENEWAL",
        "OUTLINE,true,EVENT",
        "OUTLINE,true,WORKSPACE",
        "OUTLINE,false,RENEWAL",
        "OUTLINE,false,EVENT",
    })
    void shouldRetryFenceContentionWithoutFailingAnotherReplicasFanout(
            IntegrationKind kind, boolean namedStep, Hold held) throws Exception {
        exerciseContention(kind, namedStep, held, false);
    }

    @ParameterizedTest
    @EnumSource(Hold.class)
    void shouldPropagateRejectedCommitCaptureWithoutAdapterWarnings(Hold held) throws Exception {
        exerciseContention(IntegrationKind.GITHUB, true, held, true);
    }

    private void exerciseContention(IntegrationKind kind, boolean namedStep, Hold held, boolean realCapture)
            throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace first = workspaces.save(WorkspaceTestFixtures.activeWorkspace("busy-first-" + unique));
        Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("busy-other-" + unique));
        String provider = kind.name().toLowerCase(Locale.ROOT);
        String subject = switch (kind) {
            case GITHUB -> "github.fixture." + unique + ".issues";
            case GITLAB -> "gitlab.?connection." + unique + ".push";
            case SLACK -> "slack.fixture." + unique + ".message";
            case OUTLINE -> "outline." + unique + ".documents~update";
            default -> throw new IllegalArgumentException("No inbox fixture for " + kind);
        };
        String delivery = UUID.randomUUID().toString();
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        String laterDelivery = delivery + "-later";
        store.store(List.of(
                new InboxArrivals.Arrival(first.getId(), kind, subject, delivery, false, Map.of(), payload),
                new InboxArrivals.Arrival(first.getId(), kind, subject, laterDelivery, false, Map.of(), payload),
                new InboxArrivals.Arrival(other.getId(), kind, subject, delivery, false, Map.of(), payload)));
        // Prioritize only this fixture's rows; unrelated queued events stay untouched.
        jdbc.update(
                "UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE delivery_key IN (?,?)",
                delivery,
                laterDelivery);
        long laterId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key=?", Long.class, laterDelivery));
        var claimed = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.workspaceId()).isEqualTo(first.getId());
        String copy = "fixture/" + unique;
        var handler = mock(ProviderEventHandler.class);
        when(handler.key()).thenReturn(new EventTypeKey(kind, "message"));
        doAnswer(invocation -> {
                    Long workspaceId =
                            IntegrationDispatchScope.current().orElseThrow().workspaceId();
                    Workspace target = Objects.equals(workspaceId, first.getId()) ? first : other;
                    if (realCapture) captureCopy(target, copy, unique.replace("-", "") + "a".repeat(8));
                    else
                        transactions.executeWithoutResult(status -> {
                            if (namedStep && !DeliveryInbox.current().claim("persist")) return;
                            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(target, copy, 42));
                        });
                    return null;
                })
                .when(handler)
                .onMessage(any(ProviderEvent.class));
        var registry = new SimpleMeterRegistry();
        try (var logs = new LogCapture(ProviderEventConsumer.class);
                var captureLogs = new LogCapture(CommitDetailsPersister.class)) {
            var replicaOne = consumer(handler, subject, registry);
            var replicaTwo = consumer(handler, subject, registry);
            try {
                // A second database session holds the selected row through the handler's fence attempt.
                var renewal = HeldTransaction.holdIn(transactions, jdbc, () -> {
                    switch (held) {
                        case RENEWAL ->
                            assertThat(store.renew(claimed.id(), claimed.leaseEpoch(), Duration.ofMinutes(2)))
                                    .isTrue();
                        case EVENT ->
                            jdbc.queryForObject(
                                    "SELECT id FROM provider_event WHERE id=? FOR UPDATE", Long.class, claimed.id());
                        case WORKSPACE ->
                            jdbc.queryForObject(
                                    "SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, first.getId());
                    }
                });
                var handling = CompletableFuture.runAsync(() -> replicaOne.handle(claimed));
                renewal.commitAfter(handling, () -> {
                    if (held == Hold.WORKSPACE)
                        jdbc.update(
                                "UPDATE provider_event SET available_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                                claimed.id());
                    assertThat(copies(first, copy)).isZero();
                    assertThat(jdbc.queryForObject(
                                    "SELECT count(*) FROM provider_event_step WHERE event_id=?",
                                    Long.class,
                                    claimed.id()))
                            .isZero();
                    assertThat(replicaTwo.claimAndHandle()).isTrue();
                    assertThat(copies(other, copy)).isEqualTo(1);
                });
                handling.get(20, TimeUnit.SECONDS);
                jdbc.update(
                        "UPDATE provider_event SET available_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                        claimed.id());
                assertThat(jdbc.queryForObject(
                                "SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                        .isEqualTo("QUEUED");
                assertThat(jdbc.queryForObject(
                                "SELECT failures FROM provider_event WHERE id=?", Integer.class, claimed.id()))
                        .isZero();
                assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
                assertThat(captureLogs.messagesAtLeast(Level.WARN)).isEmpty();
                assertThat(registry.get(ConnectionMetricNames.INTEGRATION_INBOX_RETRY)
                                .tag("kind", provider)
                                .counter()
                                .count())
                        .isEqualTo(1);
                assertThat(registry.get(ConnectionMetricNames.INTEGRATION_EVENT_PROCESS_DURATION)
                                .tags("kind", provider, "outcome", "retried")
                                .timer()
                                .count())
                        .isEqualTo(1);
                jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", claimed.id());
                assertThat(replicaTwo.claimAndHandle()).isTrue();
                assertThat(jdbc.queryForObject(
                                "SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                        .isEqualTo("DONE");
                assertThat(copies(first, copy)).isEqualTo(1);
                assertThat(copies(other, copy)).isEqualTo(1);
                var later = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                        .orElseThrow();
                assertThat(later.id()).isEqualTo(laterId);
                assertThat(store.complete(later.id(), later.leaseEpoch())).isTrue();
                assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
                assertThat(captureLogs.messagesAtLeast(Level.WARN)).isEmpty();
            } finally {
                replicaOne.close();
                replicaTwo.close();
                registry.close();
            }
        }
    }

    @Test
    void shouldWriteNothingInAStepWhenAPauseCommitsAfterTheClaimAndHandleTheEventAfterTheResume() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-step-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        var pause = HeldTransaction.holdIn(transactions, jdbc, () -> {
            var pausing = workspaces.findById(target.getId()).orElseThrow();
            pausing.suspend();
            workspaces.saveAndFlush(pausing);
        });
        // The claim does not wait for the pause and does not see it.
        var claimed = claimedFirst(target, subject);
        // An earlier attempt met a locked row.
        jdbc.update(
                "UPDATE provider_event SET lock_wait_started_at=now() - interval '16 minutes' WHERE id=?",
                claimed.id());
        pause.commitAfter(CompletableFuture.completedFuture(null));
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(copyingHandler(target, unique), subject, registry);
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            consumer.handle(claimed);

            assertThat(copies(target, unique)).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event_step WHERE event_id=?", Long.class, claimed.id()))
                    .isZero();
            assertThat(jdbc.queryForMap(
                            "SELECT state, attempt, failures, lock_wait_started_at IS NOT NULL AS waited FROM provider_event WHERE id=?",
                            claimed.id()))
                    .containsEntry("state", "QUEUED")
                    .containsEntry("attempt", 0)
                    .containsEntry("failures", 0)
                    .containsEntry("waited", false);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();

            var paused = workspaces.findById(target.getId()).orElseThrow();
            paused.resume();
            workspaces.save(paused);
            assertThat(consumer.claimAndHandle()).isTrue();
            assertThat(copies(target, unique)).isEqualTo(1);
        } finally {
            consumer.close();
            registry.close();
        }
    }

    /** A handler that looks for the connection first finds none in a suspended workspace, and has nothing to write. */
    @Test
    void shouldHandleTheEventAfterTheResumeWhenItsHandlerEndedWithoutAWriteBecauseOfAPause() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("paused-lookup-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        target.suspend();
        workspaces.save(target);
        var copying = copyingHandler(target, unique);
        var key = copying.key();
        var handler = mock(ProviderEventHandler.class);
        when(handler.key()).thenReturn(key);
        doAnswer(invocation -> {
                    if (workspaces.findById(target.getId()).orElseThrow().getStatus()
                            == Workspace.WorkspaceStatus.ACTIVE) copying.onMessage(invocation.getArgument(0));
                    return null;
                })
                .when(handler)
                .onMessage(any(ProviderEvent.class));
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(handler, subject, registry);
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            consumer.handle(claimed);

            assertThat(jdbc.queryForMap("SELECT state, attempt, failures FROM provider_event WHERE id=?", claimed.id()))
                    .containsEntry("state", "QUEUED")
                    .containsEntry("attempt", 0)
                    .containsEntry("failures", 0);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();

            var paused = workspaces.findById(target.getId()).orElseThrow();
            paused.resume();
            workspaces.save(paused);
            assertThat(consumer.claimAndHandle()).isTrue();
            assertThat(copies(target, unique)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                    .isEqualTo("DONE");
        } finally {
            consumer.close();
            registry.close();
        }
    }

    @Test
    void shouldRunAStepBesideAnUncommittedUpdateOfTheWorkspace() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("synced-step-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(copyingHandler(target, unique), subject, registry);
        try {
            var sync = HeldTransaction.holdIn(
                    transactions,
                    jdbc,
                    () -> jdbc.update("UPDATE workspace SET display_name='Synced' WHERE id=?", target.getId()));
            sync.commitAfter(
                    CompletableFuture.runAsync(() -> consumer.handle(claimed)),
                    () -> assertThat(jdbc.queryForObject(
                                    "SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                            .isEqualTo("DONE"));
            assertThat(copies(target, unique)).isEqualTo(1);
        } finally {
            consumer.close();
            registry.close();
        }
    }

    /** Stores an event before every other one of the test database and claims it. */
    private ProviderEventStore.Claimed claimedFirst(Workspace workspace, String subject) {
        long id = StoredEventHandling.stored(store, jdbc, workspace.getId(), subject);
        jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", id);
        var claimed = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        return claimed;
    }

    private ProviderEventHandler copyingHandler(Workspace target, String copy) {
        var handler = mock(ProviderEventHandler.class);
        when(handler.key()).thenReturn(new EventTypeKey(IntegrationKind.GITHUB, "message"));
        doAnswer(call -> {
                    transactions.executeWithoutResult(status -> {
                        if (DeliveryInbox.current().claim("persist"))
                            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(target, copy, 42));
                    });
                    return null;
                })
                .when(handler)
                .onMessage(any(ProviderEvent.class));
        return handler;
    }

    private void captureCopy(Workspace target, String copy, String sha) {
        var commits = mock(CommitRepository.class);
        when(commits.findByShaAndRepositoryId(sha, 42L)).thenReturn(Optional.of(TestEntities.commit(42L, sha)));
        var persister = new CommitDetailsPersister(
                commits,
                transactions,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                mock(ApplicationEventPublisher.class));
        var details = new CommitDetails(
                sha,
                "fixture",
                null,
                "Author",
                "author@example.invalid",
                Instant.EPOCH,
                "Committer",
                "committer@example.invalid",
                Instant.EPOCH,
                0,
                0,
                0,
                List.of(),
                List.of(),
                "fixture");
        var origin = new CommitDetailsPersister.Origin(
                target.getId(),
                DataSource.WEBHOOK,
                IdentityProviderType.GITHUB,
                value -> value,
                email -> null,
                (commit, captured, author, committer) ->
                        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(target, copy, 42)),
                null);
        persister.persist(details, TestEntities.repository(42L, "fixture/repo", "main"), origin, EventAttempt.none());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("try") // The copy fence models an erasure pass while the consumer attempts its write.
    void shouldRetryAnErasureFenceWithoutHandlerErrors(boolean namedStep) {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("copy-busy-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        long id = StoredEventHandling.stored(store, jdbc, target.getId(), subject);
        jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", id);
        var claimed = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        var handler = mock(ProviderEventHandler.class);
        when(handler.key()).thenReturn(new EventTypeKey(IntegrationKind.GITHUB, "message"));
        doAnswer(call -> {
                    transactions.executeWithoutResult(status -> {
                        if (namedStep) DeliveryInbox.current().claim("persist");
                        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(target, unique, 42));
                    });
                    return null;
                })
                .when(handler)
                .onMessage(any(ProviderEvent.class));
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(handler, subject, registry);
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            try (var erasure = copyFence.erase()) {
                consumer.handle(claimed);
            }
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(jdbc.queryForObject("SELECT failures FROM provider_event WHERE id=?", Integer.class, id))
                    .isZero();
            assertThat(copies(target, unique)).isZero();
            jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", id);
            assertThat(consumer.claimAndHandle()).isTrue();
            assertThat(copies(target, unique)).isEqualTo(1);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        } finally {
            consumer.close();
            registry.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true"})
    void shouldRetryLockContentionWithoutAHandlerErrorAndWarnWhenItRecurs(boolean translated, boolean recurring) {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("lock-timeout-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        long id = StoredEventHandling.stored(store, jdbc, target.getId(), subject);
        // The claim counts one more attempt.
        int earlierAttempts = recurring ? properties.poison().maxAttempts() - 1 : 0;
        jdbc.update(
                "UPDATE provider_event SET available_at='-infinity'::timestamptz, attempt=? WHERE id=?",
                earlierAttempts,
                id);
        var claimed = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        var handler = mock(ProviderEventHandler.class);
        when(handler.key()).thenReturn(new EventTypeKey(IntegrationKind.GITHUB, "message"));
        RuntimeException lockTimeout = translated
                ? new CannotAcquireLockException("canceling statement due to lock timeout")
                : new IllegalStateException(
                        "untranslated", new SQLException("canceling statement due to lock timeout", "55P03"));
        doThrow(lockTimeout).when(handler).onMessage(any(ProviderEvent.class));
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(handler, subject, registry);
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            consumer.handle(claimed);

            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(jdbc.queryForObject("SELECT failures FROM provider_event WHERE id=?", Integer.class, id))
                    .isZero();
            assertThat(logs.messagesAtLeast(Level.ERROR)).isEmpty();
            if (recurring)
                assertThat(logs.messagesAtLeast(Level.WARN)).containsExactly("Provider event waits for a lock");
            else assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        } finally {
            consumer.close();
            registry.close();
        }
    }

    private long copies(Workspace workspace, String name) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM repository_to_monitor WHERE workspace_id=? AND name_with_owner=?",
                Long.class,
                workspace.getId(),
                name));
    }

    private ProviderEventConsumer consumer(ProviderEventHandler handler, String subject, SimpleMeterRegistry registry) {
        var resolver = mock(ProviderEventHandlerResolver.class);
        when(resolver.dispatch(subject)).thenReturn(Optional.of(handler));
        when(resolver.claimableKeys()).thenAnswer(call -> this.resolver.claimableKeys());
        return new ProviderEventConsumer(
                store,
                resolver,
                List.of(),
                inbox,
                new ProviderEventErrorHandler(properties, registry, store, clock),
                traceContext,
                new ProviderEventMetrics(registry, clock),
                mock(ConnectionActivityRecorder.class),
                new ProviderEventNotifications(null),
                properties,
                mock(ApplicationEventPublisher.class),
                clock);
    }
}
