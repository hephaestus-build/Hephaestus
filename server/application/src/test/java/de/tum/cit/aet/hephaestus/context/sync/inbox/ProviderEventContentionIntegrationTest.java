package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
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
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private Clock clock;

    @Autowired
    private PersonDataCopyFence copyFence;

    /** For the calls that the test makes itself. The consumer and its handlers keep the beans of the application. */
    private ProviderEventStore callerStore;

    private TransactionTemplate callerTransactions;

    @BeforeEach
    void standInForCallers() {
        callerStore = fixtureSql.asCaller(store);
        callerTransactions = fixtureSql.asCaller(transactions);
        workspaces = fixtureSql.asCaller(workspaces);
        providers = fixtureSql.asCaller(providers);
        repositories = fixtureSql.asCaller(repositories);
    }

    private enum Hold {
        RENEWAL,
        EVENT,
        WORKSPACE
    }

    @UnboundEntryPoint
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

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(Hold.class)
    void shouldPropagateRejectedCommitCaptureWithoutAdapterWarnings(Hold held) throws Exception {
        exerciseContention(IntegrationKind.GITHUB, true, held, true);
    }

    private void exerciseContention(IntegrationKind kind, boolean namedStep, Hold held, boolean realCapture)
            throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace first = workspaceWithSource("busy-first-" + unique);
        Workspace other = workspaceWithSource("busy-other-" + unique);
        String provider = kind.name().toLowerCase(Locale.ROOT);
        String subject = switch (kind.name()) {
            case "GITHUB" -> "github.fixture." + unique + ".issues";
            case "GITLAB" -> "gitlab.?connection." + unique + ".push";
            case "SLACK" -> "slack.fixture." + unique + ".message";
            case "OUTLINE" -> "outline." + unique + ".documents~update";
            default -> throw new IllegalArgumentException("No inbox fixture for " + kind);
        };
        String delivery = UUID.randomUUID().toString();
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        String laterDelivery = delivery + "-later";
        callerStore.store(List.of(
                new InboxArrivals.Arrival(
                        first.getId(), kind, subject, delivery, false, ProviderEvents.details(), payload),
                new InboxArrivals.Arrival(
                        first.getId(), kind, subject, laterDelivery, false, ProviderEvents.details(), payload),
                new InboxArrivals.Arrival(
                        other.getId(), kind, subject, delivery, false, ProviderEvents.details(), payload)));
        // Prioritize only this fixture's rows; unrelated queued events stay untouched.
        jdbc.update(
                "UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE delivery_key IN (?,?)",
                delivery,
                laterDelivery);
        long laterId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key=?", Long.class, laterDelivery));
        var claimed = StoredEventHandling.claim(callerStore, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.workspaceId()).isEqualTo(first.getId());
        String copy = "fixture/" + unique;
        var handler = StoredEventHandling.handler(new EventTypeKey(kind, "message"), (deliveryEvent, attempt) -> {
            Long workspaceId = deliveryEvent.workspaceId();
            Workspace target = Objects.equals(workspaceId, first.getId()) ? first : other;
            if (realCapture) captureCopy(attempt, target, copy, unique.replace("-", "") + "a".repeat(8));
            else
                transactions.executeWithoutResult(status -> {
                    if (namedStep && !attempt.claim("persist")) return;
                    monitors.saveAndFlush(connectedRepository(target, copy, 42));
                });
        });
        var registry = new SimpleMeterRegistry();
        try (var logs = new LogCapture(ProviderEventConsumer.class);
                var captureLogs = new LogCapture(CommitDetailsPersister.class)) {
            var replicaOne = consumer(handler, subject, registry);
            var replicaTwo = consumer(handler, subject, registry);
            try {
                // A second database session holds the selected row through the handler's fence attempt.
                var renewal = HeldTransaction.holdIn(callerTransactions, jdbc, () -> {
                    switch (held) {
                        case RENEWAL ->
                            assertThat(callerStore.renew(claimed.id(), claimed.leaseEpoch(), Duration.ofMinutes(2)))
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
                assertThat(registry.get(InboxMetricNames.RETRY)
                                .tag("kind", provider)
                                .counter()
                                .count())
                        .isEqualTo(1);
                assertThat(registry.get(InboxMetricNames.EVENT_PROCESS_DURATION)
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
                var later = StoredEventHandling.claim(callerStore, resolver, Duration.ofMinutes(2))
                        .orElseThrow();
                assertThat(later.id()).isEqualTo(laterId);
                assertThat(callerStore.complete(later.id(), later.leaseEpoch())).isTrue();
                assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
                assertThat(captureLogs.messagesAtLeast(Level.WARN)).isEmpty();
            } finally {
                replicaOne.close();
                replicaTwo.close();
                registry.close();
            }
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldWriteNothingInAStepWhenAPauseCommitsAfterTheClaimAndHandleTheEventAfterTheResume() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaceWithSource("paused-step-" + unique);
        String subject = "github.fixture." + unique + ".issues";
        var pause = HeldTransaction.holdIn(callerTransactions, jdbc, () -> {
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
    @UnboundEntryPoint
    @Test
    void shouldHandleTheEventAfterTheResumeWhenItsHandlerEndedWithoutAWriteBecauseOfAPause() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaceWithSource("paused-lookup-" + unique);
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        target.suspend();
        workspaces.save(target);
        var handler = StoredEventHandling.handler(new EventTypeKey(IntegrationKind.GITHUB, "message"), attempt -> {
            if (workspaces.findById(target.getId()).orElseThrow().getStatus() == Workspace.WorkspaceStatus.ACTIVE) {
                copy(attempt, target, unique);
            }
        });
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

    @UnboundEntryPoint
    @Test
    void shouldRunAStepBesideAnUncommittedUpdateOfTheWorkspace() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaceWithSource("synced-step-" + unique);
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(copyingHandler(target, unique), subject, registry);
        try {
            var sync = HeldTransaction.holdIn(
                    callerTransactions,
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

    @UnboundEntryPoint
    @Test
    void shouldLetAnotherClaimerTakeTheEventWhenTheOutcomeWriteStalls() throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaceWithSource("late-outcome-" + unique);
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        var writing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        // Stall before the transaction takes the row lock. Both renewal and the reaper skip a locked row.
        var delayed = mock(ProviderEventStore.class, delegatesTo(store));
        doAnswer(call -> {
                    writing.countDown();
                    assertThat(resume.await(20, TimeUnit.SECONDS)).isTrue();
                    return callerStore.complete(claimed.id(), claimed.leaseEpoch());
                })
                .when(delayed)
                .complete(claimed.id(), claimed.leaseEpoch());
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(
                copyingHandler(target, unique),
                subject,
                registry,
                delayed,
                properties,
                mock(ApplicationEventPublisher.class));
        var tick = new CompletableFuture<Void>();
        var handling = CompletableFuture.runAsync(() -> consumer.handle(claimed, tick::thenRun));
        try {
            ProviderEventStore.Claimed next;
            try {
                assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(copies(target, unique)).isOne();
                advancePastOriginalLease(claimed, tick);
                consumer.reap();
                jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", claimed.id());
                next = StoredEventHandling.claim(callerStore, resolver, ProviderEventConsumer.LEASE)
                        .orElseThrow();
                assertThat(next.id()).isEqualTo(claimed.id());
                assertThat(next.leaseEpoch()).isGreaterThan(claimed.leaseEpoch());
            } finally {
                resume.countDown();
                handling.get(20, TimeUnit.SECONDS);
            }
            assertThat(registry.get(InboxMetricNames.EVENT_DROPPED)
                            .tag("reason", "lease-lost")
                            .counter()
                            .count())
                    .isOne();
            assertThat(callerStore.complete(next.id(), next.leaseEpoch())).isTrue();
        } finally {
            consumer.close();
            registry.close();
        }
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRenewUntilAnInterruptedHandlerEndsEvenAfterTheStopGrace(boolean shutdown) throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("slow-stop-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var handler = StoredEventHandling.handler(new EventTypeKey(IntegrationKind.GITHUB, "issues"), attempt -> {
            started.countDown();
            while (true) {
                try {
                    finish.await();
                    return;
                } catch (InterruptedException ignored) {
                    interrupted.countDown();
                }
            }
        });
        var registry = new SimpleMeterRegistry();
        var settings = shutdown
                ? properties
                : ProviderEventConsumerPropertiesFixture.withHandlerTimeout(Duration.ofSeconds(3));
        var events = mock(ApplicationEventPublisher.class);
        var consumer = consumer(handler, subject, registry, store, settings, events);
        var tick = new CompletableFuture<Void>();
        var handling = new FutureTask<>(() -> consumer.handle(claimed, tick::thenRun), true);
        Thread claimer = Thread.ofPlatform().start(handling);
        try {
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                if (shutdown) {
                    consumer.stopping();
                    claimer.interrupt();
                }
                assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
                // The grace uses a timed wait. Only the wait for the handler to end has no deadline.
                await().atMost(Duration.ofSeconds(10)).until(() -> claimer.getState() == Thread.State.WAITING);
                advancePastOriginalLease(claimed, tick);
                assertThat(jdbc.queryForObject(
                                "SELECT leased_until > clock_timestamp() FROM provider_event WHERE id=?",
                                Boolean.class,
                                claimed.id()))
                        .isTrue();
                // Only a timeout restarts the server: a server that stops ends the handler with its process.
                verify(events, times(shutdown ? 0 : 1))
                        .publishEvent(ArgumentMatchers.<AvailabilityChangeEvent<?>>argThat(
                                event -> event.getState() == LivenessState.BROKEN));
            } finally {
                finish.countDown();
                handling.get(20, TimeUnit.SECONDS);
            }
            assertThat(jdbc.queryForMap("SELECT state, attempt, failures FROM provider_event WHERE id=?", claimed.id()))
                    .containsEntry("state", "QUEUED")
                    .containsEntry("attempt", shutdown ? 0 : 1)
                    .containsEntry("failures", shutdown ? 0 : 1);
        } finally {
            consumer.close();
            // A stop gives the event back as due, and it would come before the event of the next test.
            jdbc.update(
                    "UPDATE provider_event SET available_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                    claimed.id());
            registry.close();
        }
    }

    private void advancePastOriginalLease(ProviderEventStore.Claimed claimed, CompletableFuture<Void> tick) {
        // Run the next renewal, unless cancelled, with a minute left. Then only a renewed lease survives.
        jdbc.update(
                "UPDATE provider_event SET leased_until=clock_timestamp()+interval '1 minute' WHERE id=?",
                claimed.id());
        tick.complete(null);
        jdbc.update(
                "UPDATE provider_event SET leased_until=leased_until-interval '61 seconds' WHERE id=?", claimed.id());
    }

    private Workspace workspaceWithSource(String slug) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
        WorkspaceTestFixtures.retainedSource(workspace.getId());
        return workspace;
    }

    /** Stores an event before every other one of the test database and claims it. */
    private ProviderEventStore.Claimed claimedFirst(Workspace workspace, String subject) {
        long id = StoredEventHandling.stored(callerStore, jdbc, workspace.getId(), subject);
        jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", id);
        var claimed = StoredEventHandling.claim(callerStore, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        return claimed;
    }

    private EventHandler copyingHandler(Workspace target, String copy) {
        return StoredEventHandling.handler(
                new EventTypeKey(IntegrationKind.GITHUB, "message"), attempt -> copy(attempt, target, copy));
    }

    private void copy(EventSteps attempt, Workspace target, String copy) {
        transactions.executeWithoutResult(status -> {
            if (attempt.claim("persist")) {
                monitors.saveAndFlush(connectedRepository(target, copy, 42));
            }
        });
    }

    private void captureCopy(EventSteps attempt, Workspace target, String copy, String sha) {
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
                (commit, captured, author, committer) -> monitors.saveAndFlush(connectedRepository(target, copy, 42)),
                null);
        persister.persist(details, new RepositoryRef(42L, "fixture/repo", "main"), origin, attempt);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("try") // The copy fence models an erasure pass while the consumer attempts its write.
    void shouldRetryAnErasureFenceWithoutHandlerErrors(boolean namedStep) {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaceWithSource("copy-busy-" + unique);
        String subject = "github.fixture." + unique + ".issues";
        long id = StoredEventHandling.stored(callerStore, jdbc, target.getId(), subject);
        jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", id);
        var claimed = StoredEventHandling.claim(callerStore, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        var handler = StoredEventHandling.handler(new EventTypeKey(IntegrationKind.GITHUB, "message"), attempt -> {
            transactions.executeWithoutResult(status -> {
                if (namedStep) attempt.claim("persist");
                monitors.saveAndFlush(connectedRepository(target, unique, 42));
            });
        });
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

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true"})
    void shouldRetryLockContentionWithoutAHandlerErrorAndWarnWhenItRecurs(boolean translated, boolean recurring) {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("lock-timeout-" + unique));
        String subject = "github.fixture." + unique + ".issues";
        long id = StoredEventHandling.stored(callerStore, jdbc, target.getId(), subject);
        // The claim counts one more attempt.
        int earlierAttempts = recurring ? properties.retry().maxAttempts() - 1 : 0;
        jdbc.update(
                "UPDATE provider_event SET available_at='-infinity'::timestamptz, attempt=? WHERE id=?",
                earlierAttempts,
                id);
        var claimed = StoredEventHandling.claim(callerStore, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.id()).isEqualTo(id);
        RuntimeException lockTimeout = translated
                ? new CannotAcquireLockException("canceling statement due to lock timeout")
                : new IllegalStateException(
                        "untranslated", new SQLException("canceling statement due to lock timeout", "55P03"));
        var handler = StoredEventHandling.handler(new EventTypeKey(IntegrationKind.GITHUB, "message"), attempt -> {
            throw lockTimeout;
        });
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

    /**
     * A step that renames a repository loses to another write in one of two ways. The claim of the repository finds the
     * row taken and does not wait. Or the commit loses a deadlock: the item follows the name only then, and the other
     * write holds that item and wants the repository. Either way the event returns to its queue without a failure, and
     * the next attempt has the whole effect once.
     */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHandleTheEventOnceWhenItsStepLosesTheRepositoryOrItsCommitADeadlock(boolean atCommit) throws Exception {
        String unique = UUID.randomUUID().toString();
        var target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("lost-step-" + unique));
        var repository = repository("fixture/" + unique);
        long repositoryId = Objects.requireNonNull(repository.getId());
        // Only an active connection supplies an item.
        long connection = WorkFixtures.active(target.getId(), new ItemKind(ItemKind.GITHUB_REPOSITORY));
        long itemId = fixtureSql
                .first()
                .bind()
                .call(() -> WorkFixtures.supply(
                        target.getId(),
                        connection,
                        new ItemKind(ItemKind.GITHUB_REPOSITORY),
                        Long.toString(repository.getNativeId()),
                        null))
                .itemId();
        String subject = "github.fixture." + unique + ".issues";
        var claimed = claimedFirst(target, subject);
        var renamed = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        var other = CompletableFuture.runAsync(() -> callerTransactions.executeWithoutResult(status -> {
            if (atCommit) jdbc.queryForObject("SELECT id FROM item WHERE id=? FOR SHARE", Long.class, itemId);
            else
                jdbc.queryForObject("SELECT id FROM github.repository WHERE id=? FOR UPDATE", Long.class, repositoryId);
            holder.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            try {
                assertThat(renamed.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            if (atCommit)
                jdbc.queryForObject("SELECT id FROM github.repository WHERE id=? FOR UPDATE", Long.class, repositoryId);
        }));
        int holderPid = holder.get(20, TimeUnit.SECONDS);
        var handler = StoredEventHandling.handler(
                new EventTypeKey(IntegrationKind.GITHUB, "message"),
                attempt -> transactions.executeWithoutResult(status -> {
                    if (!attempt.claim("persist")) return;
                    assertThat(repositories.acquireIndexClaim(repositoryId)).isPresent();
                    jdbc.update(
                            "UPDATE github.repository SET name_with_owner=? WHERE id=?",
                            "renamed/" + unique,
                            repositoryId);
                    monitors.saveAndFlush(connectedRepository(target, unique, 42));
                    if (renamed.getCount() == 0) return;
                    renamed.countDown();
                    // PostgreSQL looks for a deadlock once in each wait, so the wait that starts last finds it. The
                    // other
                    // write waits past that time first, and the commit is the one that fails.
                    await().atMost(4, TimeUnit.SECONDS)
                            .until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                                    SELECT EXISTS (SELECT FROM pg_locks WHERE pid=? AND NOT granted
                                        AND waitstart < clock_timestamp() - 1.5 * current_setting('deadlock_timeout')::interval)
                                    """, Boolean.class, holderPid)));
                }));
        var registry = new SimpleMeterRegistry();
        var consumer = consumer(handler, subject, registry);
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            consumer.handle(claimed);
            renamed.countDown();
            other.get(20, TimeUnit.SECONDS);

            assertThat(jdbc.queryForMap("SELECT state, failures FROM provider_event WHERE id=?", claimed.id()))
                    .containsEntry("state", "QUEUED")
                    .containsEntry("failures", 0);
            assertThat(copies(target, unique)).isZero();
            assertThat(titleOf(itemId)).isEqualTo("fixture/" + unique);

            jdbc.update("UPDATE provider_event SET available_at='-infinity'::timestamptz WHERE id=?", claimed.id());
            assertThat(consumer.claimAndHandle()).isTrue();

            assertThat(jdbc.queryForMap("SELECT state, failures FROM provider_event WHERE id=?", claimed.id()))
                    .containsEntry("state", "DONE")
                    .containsEntry("failures", 0);
            assertThat(copies(target, unique)).isOne();
            assertThat(titleOf(itemId)).isEqualTo("renamed/" + unique);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        } finally {
            consumer.close();
            registry.close();
        }
    }

    private Repository repository(String name) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("fixture");
        repository.setNameWithOwner(name);
        repository.setHtmlUrl("https://github.com/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        return repositories.saveAndFlush(repository);
    }

    private @Nullable String titleOf(long itemId) {
        return jdbc.queryForObject("SELECT title FROM item WHERE id=?", String.class, itemId);
    }

    private long copies(Workspace workspace, String name) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.connected_repository WHERE workspace_id=? AND name_with_owner=?",
                Long.class,
                workspace.getId(),
                name));
    }

    private ProviderEventConsumer consumer(EventHandler handler, String subject, SimpleMeterRegistry registry) {
        return consumer(handler, subject, registry, store, properties, mock(ApplicationEventPublisher.class));
    }

    private ProviderEventConsumer consumer(
            EventHandler handler,
            String subject,
            SimpleMeterRegistry registry,
            ProviderEventStore store,
            ProviderEventConsumerProperties properties,
            ApplicationEventPublisher events) {
        var resolver = mock(ProviderEventHandlerResolver.class);
        when(resolver.dispatch(subject)).thenReturn(Optional.of(handler));
        when(resolver.claimableKeys()).thenAnswer(call -> this.resolver.claimableKeys());
        // A claimer binds the organization before it calls the consumer.
        return fixtureSql.asCaller(new ProviderEventConsumer(
                store,
                resolver,
                List.of(),
                inbox,
                new ProviderEventErrorHandler(properties, registry, store, clock, EventTraceContexts.subjects()),
                traceContext,
                new ProviderEventMetrics(registry, clock, EventTraceContexts.subjects()),
                new ProviderEventNotifications(null),
                properties,
                events,
                clock));
    }
}
