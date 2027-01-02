package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class ProviderEventErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private ProviderEventPersonDataCatalog catalog;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectedProjectRepository gitLabProjects;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private Clock clock;

    @BeforeEach
    void standInForCallers() {
        workspaces = fixtureSql.asCaller(workspaces);
        connections = fixtureSql.asCaller(connections);
        providers = fixtureSql.asCaller(providers);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldDropLateWritesWhenLeasedPayloadsAreErasedAcrossWorkspaces(IntegrationKind kind) throws Exception {
        lateWriteAfterErasure(kind, true);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldFenceNaturalKeyWritesWithoutAnExplicitStepAfterErasure(IntegrationKind kind) throws Exception {
        lateWriteAfterErasure(kind, false);
    }

    @SuppressWarnings("try") // The erasure lease covers all selected stores, as PersonDataService does.
    private void lateWriteAfterErasure(IntegrationKind kind, boolean namedStep) throws Exception {
        String unique = UUID.randomUUID().toString();
        Workspace target = workspaces.save(WorkspaceTestFixtures.activeWorkspace("erase-a-" + unique));
        WorkspaceTestFixtures.connectGitHubApp(connections, target, target.getId());
        Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("erase-b-" + unique));
        String origin = "https://" + unique + ".invalid";
        var provider = providers.save(new IdentityProvider(IdentityProviderType.valueOf(kind.name()), origin));
        String person = IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind) ? "42" : "U42";
        String body = IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind)
                ? "{\"sender\":{\"id\":42,\"login\":\"erased-person\"},\"text\":\"private-" + unique + "\"}"
                : "{\"user\":\"U42\",\"text\":\"private-" + unique + "\"}";
        String prefix = kind.name().toLowerCase(Locale.ROOT);
        String subject = prefix + ".T1." + unique + ".message";
        var details = ProviderEvents.from(Objects.requireNonNull(provider.getId()), origin);
        var held = leased(target, subject, details, body);
        var samePersonElsewhere = leased(other, subject, details, body);
        var otherOrigin = leased(
                other,
                prefix + ".T1.another-source-" + unique + ".message",
                ProviderEvents.from("https://other-" + unique + ".invalid"),
                body);
        var unrelated = leased(other, prefix + ".T1.other-" + unique + ".message", details, "{}");
        var scope = new PersonScope(
                null,
                List.of(new PersonIdentity(
                        Objects.requireNonNull(provider.getId()),
                        person,
                        IntegrationKind.SLACK.equals(kind) ? "T1" : null)),
                List.of());
        var preparationStarted = new CountDownLatch(1);
        var finishPreparation = new CountDownLatch(1);
        String derivedCopy = "private/" + unique;
        var handler = StoredEventHandling.handler(new EventTypeKey(kind, "message"), attempt -> {
            preparationStarted.countDown();
            await(finishPreparation);
            transactions.executeWithoutResult(status -> {
                if (namedStep && !attempt.claim("persist")) return;
                monitors.saveAndFlush(connectedRepository(target, derivedCopy, 42));
            });
        });
        var registry = new SimpleMeterRegistry();
        try (var workers = Executors.newSingleThreadExecutor()) {
            var consumer = consumer(handler, subject, registry, mock(ApplicationEventPublisher.class));
            try {
                var handling = workers.submit(() -> consumer.handle(held));
                try {
                    assertThat(preparationStarted.await(10, TimeUnit.SECONDS)).isTrue();
                    try (var erasure = copyFence.erase()) {
                        var contributor = personDataSteps.of(catalog).stream()
                                .filter(candidate -> candidate.store().equals("provider_event"))
                                .findFirst()
                                .orElseThrow();
                        var selection = contributor.select(scope);
                        assertThat(selection.rows()).hasSize(2);
                        assertThat(contributor.erase(selection, scope)).isEqualTo(2);
                    }
                    assertThat(exists(held.id())).isFalse();
                    assertThat(exists(samePersonElsewhere.id())).isFalse();
                    assertThat(exists(unrelated.id())).isTrue();
                    assertThat(exists(otherOrigin.id())).isTrue();
                } finally {
                    finishPreparation.countDown();
                }
                handling.get(20, TimeUnit.SECONDS);
                assertThat(fixtureRows.queryForObject(
                                "SELECT count(*) FROM github.connected_repository WHERE workspace_id=? AND name_with_owner=?",
                                Long.class,
                                target.getId(),
                                derivedCopy))
                        .isZero();
                assertThat(fixtureRows.queryForObject(
                                "SELECT count(*) FROM provider_event_step WHERE event_id IN (?, ?)",
                                Long.class,
                                held.id(),
                                samePersonElsewhere.id()))
                        .isZero();
                assertThat(fixtureRows.queryForObject(
                                "SELECT count(*) FROM provider_event WHERE source_server_url=? AND convert_from(payload,'UTF8') LIKE ?",
                                Long.class,
                                origin,
                                "%private-" + unique + "%"))
                        .isZero();
                assertThat(registry.get(InboxMetricNames.EVENT_DROPPED)
                                .tag("kind", prefix)
                                .tag("reason", "erased-during-processing")
                                .counter()
                                .count())
                        .isEqualTo(1);
                assertThat(registry.find(InboxMetricNames.RETRY).counter()).isNull();
                assertThat(exists(held.id())).isFalse();
            } finally {
                finishPreparation.countDown();
                consumer.close();
            }
        }
    }

    @Test
    void shouldFindHandledMessagesBySubjectWithoutTheirPayloads() {
        String unique = UUID.randomUUID().toString();
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("handled-" + unique));
        String origin = "https://" + unique + ".invalid";
        var provider = providers.save(new IdentityProvider(IdentityProviderType.SLACK, origin));
        var details = ProviderEvents.from(Objects.requireNonNull(provider.getId()), origin);
        var own = leased(workspace, "slack.T1.U42.message_im", details, "{\"user\":\"U42\"}");
        assertThat(WorkFixtures.inWorkspace(workspace.getId(), () -> store.complete(own.id(), own.leaseEpoch())))
                .isTrue();
        var otherServer = providers.save(
                new IdentityProvider(IdentityProviderType.SLACK, "https://other-" + unique + ".invalid"));
        var distinct = leased(
                workspace,
                "slack.T1.U42.message_im",
                ProviderEvents.from(Objects.requireNonNull(otherServer.getId()), origin),
                "{}");
        var ofAnother = leased(workspace, "slack.T1.U43.message_im", details, "{\"user\":\"U43\"}");
        var ofAnotherTeam = leased(workspace, "slack.T2.U42.message_im", details, "{\"user\":\"U42\"}");
        for (var event : List.of(ofAnother, ofAnotherTeam, distinct))
            assertThat(WorkFixtures.inWorkspace(
                            workspace.getId(), () -> store.complete(event.id(), event.leaseEpoch())))
                    .isTrue();
        var scope = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "U42", "T1")), List.of());
        var contributor = personDataSteps.of(catalog).stream()
                .filter(candidate -> candidate.store().equals("provider_event"))
                .findFirst()
                .orElseThrow();

        Long erased = transactions.execute(status -> contributor.erase(contributor.select(scope), scope));

        assertThat(erased).isEqualTo(1);
        assertThat(exists(own.id())).isFalse();
        assertThat(exists(distinct.id())).isTrue();
        assertThat(exists(ofAnother.id())).isTrue();
        assertThat(exists(ofAnotherTeam.id())).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseALateWriteAndSettlementWhenTheConnectionErasureCommitsDuringHandling(boolean namedStep) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("late-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitLab(connections, workspace, "https://gitlab.example.com");
        long id = workspace.getId();
        var kind = IntegrationKind.GITLAB;
        var connection = connections.findActive(id, kind).orElseThrow();
        long held = StoredEventHandling.leased(store, jdbc, id, "gitlab.?connection." + connection.getId() + ".issue");
        lifecycle.disconnect(
                connection,
                new ConnectionLifecycle.Cause(
                        "DISCONNECT", "SYSTEM", "test", UUID.randomUUID().toString(), null),
                strategies.require(kind));

        var race = meetings.meet(
                Tx.stopping(() -> finishWrite(workspace, held, namedStep), "SELECT payload FROM provider_event"),
                Tx.running(() -> erasures.eraseDue(id, connection.getId())));

        assertThat(race.secondWaited()).isFalse();
        assertThat(race.second()).isEqualTo(ConnectionErasures.Outcome.DONE);
        assertThat(race.first()).isFalse();
        assertThat(gitLabProjects.findAllByWorkspaceId(id)).isEmpty();
    }

    private boolean hasStep(Workspace workspace, long event, String step) {
        return WorkFixtures.inWorkspace(workspace.getId(), () -> store.hasStep(event, step));
    }

    private boolean finishWrite(Workspace workspace, long held, boolean namedStep) {
        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        held,
                        1,
                        Instant.now(),
                        attempt -> transactions.executeWithoutResult(status -> {
                            assertThat(fixtureRows.queryForObject(
                                            "SELECT payload FROM provider_event WHERE id = ?", byte[].class, held))
                                    .isNotEmpty();
                            if (namedStep) {
                                attempt.claim("persist");
                                throw new AssertionError("The handler reached its write");
                            }
                            gitLabProjects.saveAndFlush(ConnectedProjectFixtures.connected(
                                    Objects.requireNonNull(workspace.getId()),
                                    WorkspaceTestFixtures.sourceId(workspace.getId()),
                                    "late/project",
                                    42));
                        })))
                .isInstanceOf(ProviderEventFenceException.class)
                .hasMessage("lease-lost");
        return WorkFixtures.inWorkspace(workspace.getId(), () -> store.complete(held, 1));
    }

    @Test
    void shouldRejectAnOldLeaseEpochBeforeItWrites() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("epoch-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
        var event = leased(workspace, "github.acme.epoch.issues", ProviderEvents.details(), "{}");
        fixtureRows.update("UPDATE provider_event SET lease_epoch=2 WHERE id=?", event.id());
        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        event.id(),
                        1,
                        Instant.now(),
                        attempt -> transactions.executeWithoutResult(status -> {
                            attempt.claim("persist");
                            monitors.saveAndFlush(connectedRepository(workspace, "must/not-exist", 42));
                        })))
                .isInstanceOf(ProviderEventFenceException.class)
                .hasMessage("lease-lost");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.connected_repository WHERE workspace_id=?",
                        Long.class,
                        workspace.getId()))
                .isZero();
    }

    @Test
    void shouldFenceNestedIndependentWritesWithoutLockingAgainstItsOwnOuterStep() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("nested-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
        var event = leased(workspace, "github.acme.nested.issues", ProviderEvents.details(), "{}");
        var requiresNew = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        StoredEventHandling.dispatch(
                inbox,
                event.id(),
                1,
                Instant.now(),
                attempt -> transactions.executeWithoutResult(status -> {
                    assertThat(attempt.claim("outer")).isTrue();
                    requiresNew.executeWithoutResult(
                            inner -> monitors.saveAndFlush(connectedRepository(workspace, "survives/nested", 42)));
                }));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.connected_repository WHERE workspace_id=?",
                        Long.class,
                        workspace.getId()))
                .isEqualTo(1);
        assertThat(hasStep(workspace, event.id(), "outer")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("try") // A separate erasure session must not wait for a writer that holds domain locks.
    void shouldRollBackWithoutWaitingWhenErasureOwnsTheCopyFence(boolean namedStep) throws Exception {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("busy-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
        var event = leased(workspace, "github.acme.busy.issues", ProviderEvents.details(), "{}");
        try (var erasure = copyFence.erase();
                var workers = Executors.newSingleThreadExecutor()) {
            var writing =
                    workers.submit(OrganizationJobs.capture(() -> assertThatThrownBy(() -> StoredEventHandling.dispatch(
                                    inbox,
                                    event.id(),
                                    1,
                                    Instant.now(),
                                    attempt -> transactions.executeWithoutResult(status -> {
                                        if (namedStep) attempt.claim("persist");
                                        monitors.saveAndFlush(connectedRepository(workspace, "must/not-exist", 42));
                                    })))
                            .isInstanceOf(TransientDataAccessResourceException.class)));
            writing.get(10, TimeUnit.SECONDS);
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.connected_repository WHERE workspace_id=?",
                        Long.class,
                        workspace.getId()))
                .isZero();
        assertThat(hasStep(workspace, event.id(), "persist")).isFalse();
        assertThat(exists(event.id())).isTrue();
    }

    @Test
    void shouldRecordErasureAfterAConcurrentDeleteCommits() throws Exception {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("deleting-" + UUID.randomUUID()));
        var event = leased(workspace, "github.acme.deleting.issues", ProviderEvents.details(), "{}");
        var deletion = HeldTransaction.holdIn(
                fixtureSql.transactionsOf(workspace.getId()),
                jdbc,
                () -> fixtureRows.update("DELETE FROM provider_event WHERE id=?", event.id()));
        var outcome = CompletableFuture.runAsync(OrganizationJobs.capture(() -> assertThatThrownBy(
                        () -> OrganizationJobs.workspace(workspace.getId()).run(() -> store.assertLease(event.id(), 1)))
                .isInstanceOf(ProviderEventFenceException.class)
                .hasMessage("erased-during-processing")));
        deletion.commitAfter(outcome);
        outcome.get(10, TimeUnit.SECONDS);
        assertThat(exists(event.id())).isFalse();
    }

    @Test
    void shouldSkipFencedRowsDuringRenewalAndReapingWithoutBlockingOtherLeases() throws Exception {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("renew-" + UUID.randomUUID()));
        var held = leased(workspace, "github.acme.held.issues", ProviderEvents.details(), "{}");
        var other = leased(workspace, "github.acme.other.issues", ProviderEvents.details(), "{}");
        fixtureRows.update(
                "UPDATE provider_event SET leased_until=clock_timestamp()-interval '1 second' WHERE id IN (?,?)",
                held.id(),
                other.id());
        var inWorkspace = fixtureSql.transactionsOf(workspace.getId());
        var write = HeldTransaction.holdIn(inWorkspace, jdbc, () -> store.claimStep(held.id(), 1, "persist"));
        try {
            inWorkspace.executeWithoutResult(status -> {
                store.boundStatements(Duration.ofSeconds(1));
                assertThat(store.renew(other.id(), 1, Duration.ofMinutes(2))).isTrue();
                store.reapExpired(1);
                assertThat(store.renew(held.id(), 1, Duration.ofMinutes(2))).isTrue();
            });
            assertThat(fixtureRows.queryForObject(
                            "SELECT state FROM provider_event WHERE id=?", String.class, held.id()))
                    .isEqualTo("LEASED");
            assertThat(fixtureRows.queryForObject(
                            "SELECT failures FROM provider_event WHERE id=?", Integer.class, held.id()))
                    .isZero();
        } finally {
            write.commitAfter(CompletableFuture.completedFuture(null));
        }
        inWorkspace.executeWithoutResult(status -> store.reapExpired(1));
        assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, held.id()))
                .isEqualTo("LEASED");
        assertThat(fixtureRows.queryForObject(
                        "SELECT failures FROM provider_event WHERE id=?", Integer.class, held.id()))
                .isZero();
        assertThat(WorkFixtures.inWorkspace(workspace.getId(), () -> store.complete(held.id(), 1)))
                .isTrue();
    }

    @Test
    @SuppressWarnings("try") // A long erasure must not stop unrelated webhook arrivals.
    void shouldKeepAdmittingPayloadsWhileErasureOwnsTheCopyFence() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("admission-" + UUID.randomUUID()));
        String delivery = UUID.randomUUID().toString();
        try (var erasure = copyFence.erase()) {
            assertThat(store.store(List.of(new InboxArrivals.Arrival(
                            workspace.getId(),
                            IntegrationKind.SLACK,
                            "slack.T1.C1.message",
                            delivery,
                            false,
                            ProviderEvents.details(),
                            "{}".getBytes(StandardCharsets.UTF_8)))))
                    .isEqualTo(1);
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, delivery))
                .isEqualTo(1);
    }

    @Test
    void shouldPropagateASwallowedWriteFenceFailureToTheConsumerBoundary() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("swallowed-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
        var event = leased(workspace, "github.acme.swallowed.issues", ProviderEvents.details(), "{}");
        fixtureRows.update("UPDATE provider_event SET lease_epoch=2 WHERE id=?", event.id());
        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, event.id(), 1, Instant.now(), attempt -> {
                    try {
                        transactions.executeWithoutResult(
                                status -> monitors.saveAndFlush(connectedRepository(workspace, "must/not-exist", 42)));
                    } catch (RuntimeException ignored) {
                        // A provider handler may catch an enrichment failure. It must not hide a failed inbox fence.
                    }
                }))
                .isInstanceOf(ProviderEventFenceException.class)
                .hasMessage("lease-lost");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.connected_repository WHERE workspace_id=?",
                        Long.class,
                        workspace.getId()))
                .isZero();
    }

    @Test
    void shouldRecognizeOnlyCommittedSelfErasureAsSuccessfulHandling() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("self-" + UUID.randomUUID()));
        var event = leased(workspace, "slack.T1.C1.channel_deleted", ProviderEvents.details(), "{}");
        boolean erased = StoredEventHandling.dispatch(
                inbox,
                event.id(),
                1,
                Instant.now(),
                attempt -> transactions.executeWithoutResult(status -> {
                    assertThat(attempt.claim("erase-channel")).isTrue();
                    assertThat(storedEvents.deleteResource(workspace.getId(), IntegrationKind.SLACK, "C1"))
                            .isEqualTo(1);
                }));
        assertThat(erased).isTrue();
        assertThat(exists(event.id())).isFalse();
        assertThat(hasStep(workspace, event.id(), "erase-channel")).isFalse();
    }

    @UnboundEntryPoint
    @Test
    void shouldCompleteSlackChannelDeletedWhenItErasesItsOwnInboxRow() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("deleted-" + UUID.randomUUID()));
        String subject = "slack.T1.C1.channel_deleted";
        var event = leased(workspace, subject, ProviderEvents.details(), """
                {"team_id":"T1","event":{"type":"channel_deleted","channel":"C1","event_ts":"1700000000.123456"}}
                """);
        var handler = StoredEventHandling.handler(
                new EventTypeKey(IntegrationKind.SLACK, "channel_deleted"),
                attempt -> transactions.executeWithoutResult(status -> {
                    if (attempt.claim("slack.channel.erase"))
                        storedEvents.deleteResource(workspace.getId(), IntegrationKind.SLACK, "C1");
                }));
        var registry = new SimpleMeterRegistry();
        var activity = mock(ApplicationEventPublisher.class);
        var consumer = consumer(handler, subject, registry, activity);
        try {
            consumer.handle(event);
            assertThat(exists(event.id())).isFalse();
            assertThat(fixtureSql.asCaller(store).hasStep(event.id(), "slack.channel.erase"))
                    .isFalse();
            assertThat(registry.get(InboxMetricNames.EVENT_PROCESS_DURATION)
                            .tag("kind", "slack")
                            .tag("outcome", "completed")
                            .timer()
                            .count())
                    .isEqualTo(1);
            assertThat(registry.find(InboxMetricNames.EVENT_DROPPED).counter()).isNull();
            verify(activity).publishEvent(new Event.Processed(workspace.getId(), "slack", "channel_deleted", null));
        } finally {
            consumer.close();
            registry.close();
        }
    }

    @Test
    void shouldKeepTheEventWhenSelfErasureRollsBack() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("rollback-" + UUID.randomUUID()));
        var event = leased(workspace, "slack.T1.C1.channel_deleted", ProviderEvents.details(), "{}");
        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        event.id(),
                        1,
                        Instant.now(),
                        attempt -> transactions.executeWithoutResult(status -> {
                            attempt.claim("slack.channel.erase");
                            storedEvents.deleteResource(workspace.getId(), IntegrationKind.SLACK, "C1");
                            throw new IllegalStateException("Rollback erasure");
                        })))
                .isInstanceOf(IllegalStateException.class);
        assertThat(exists(event.id())).isTrue();
        assertThat(hasStep(workspace, event.id(), "slack.channel.erase")).isFalse();
        assertThat(StoredEventHandling.dispatch(inbox, event.id(), 1, Instant.now(), attempt -> {}))
                .isFalse();
    }

    @Test
    void shouldRecheckTheEpochAtCommitAfterAnEarlierStepClaim() throws Exception {
        Workspace workspace =
                workspaces.save(WorkspaceTestFixtures.activeWorkspace("commit-epoch-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
        var event = leased(workspace, "github.acme.epoch.issues", ProviderEvents.details(), "{}");
        var writing = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var handler = workers.submit(OrganizationJobs.captureCall(() -> StoredEventHandling.dispatch(
                    inbox,
                    event.id(),
                    1,
                    Instant.now(),
                    attempt -> transactions.executeWithoutResult(status -> {
                        attempt.claim("persist");
                        monitors.saveAndFlush(connectedRepository(workspace, "must/not-exist", 42));
                        writing.countDown();
                        await(finish);
                    }))));
            try {
                assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
                fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
                    store.boundStatements(Duration.ofSeconds(1));
                    fixtureRows.update("UPDATE provider_event SET lease_epoch=2 WHERE id=?", event.id());
                });
            } finally {
                finish.countDown();
            }
            assertThatThrownBy(() -> handler.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ProviderEventFenceException.class);
        }
        assertThat(hasStep(workspace, event.id(), "persist")).isFalse();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.connected_repository WHERE workspace_id=?",
                        Long.class,
                        workspace.getId()))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecognizeSelfErasureWithoutANamedStep(boolean disconnect) {
        Workspace workspace =
                workspaces.save(WorkspaceTestFixtures.activeWorkspace("natural-erase-" + UUID.randomUUID()));
        var event = leased(workspace, "slack.T1.C1.channel_deleted", ProviderEvents.details(), "{}");
        assertThat(StoredEventHandling.dispatch(
                        inbox,
                        event.id(),
                        1,
                        Instant.now(),
                        attempt -> transactions.executeWithoutResult(status -> {
                            if (disconnect) storedEvents.deleteForDisconnect(workspace.getId(), IntegrationKind.SLACK);
                            else storedEvents.deleteResource(workspace.getId(), IntegrationKind.SLACK, "C1");
                        })))
                .isTrue();
        assertThat(exists(event.id())).isFalse();
    }

    @Test
    void shouldKeepAnotherActorsReplayAttributionAfterThePreviewChanges() {
        long person =
                Objects.requireNonNull(accounts.save(new Account("Person")).getId());
        long other = Objects.requireNonNull(
                accounts.save(new Account("Other person")).getId());
        Workspace workspace =
                workspaces.save(WorkspaceTestFixtures.activeWorkspace("replay-actor-" + UUID.randomUUID()));
        var event = leased(workspace, "github.acme.replay.issues", ProviderEvents.details(), "{}");
        fixtureRows.update("UPDATE provider_event SET replayed_by=? WHERE id=?", person, event.id());
        var scope = new PersonScope(person, List.of(), List.of());
        var contributor = personDataSteps.of(catalog).stream()
                .filter(store -> store.store().equals("provider_event_replay"))
                .findFirst()
                .orElseThrow();
        var selection = contributor.select(scope);
        assertThat(selection.rows()).hasSize(1);
        fixtureRows.update("UPDATE provider_event SET replayed_by=? WHERE id=?", other, event.id());
        assertThat(PersonDataBundles.records(contributor, selection, scope)).isEmpty();
        Long erased = transactions.execute(status -> contributor.erase(selection, scope));
        assertThat(erased).isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT replayed_by FROM provider_event WHERE id=?", Long.class, event.id()))
                .isEqualTo(other);
    }

    private ProviderEventConsumer consumer(
            EventHandler handler, String subject, SimpleMeterRegistry registry, ApplicationEventPublisher activity) {
        var dispatcher = mock(ProviderEventHandlerResolver.class);
        when(dispatcher.dispatch(subject)).thenReturn(Optional.of(handler));
        // A claimer binds the organization before it calls the consumer.
        return fixtureSql.asCaller(new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                inbox,
                new ProviderEventErrorHandler(properties, registry, store, clock, EventTraceContexts.subjects()),
                traceContext,
                new ProviderEventMetrics(registry, clock, EventTraceContexts.subjects()),
                new ProviderEventNotifications(null),
                properties,
                activity,
                clock));
    }

    private ProviderEventStore.Claimed leased(
            Workspace workspace, String subject, ProviderEvent.Details details, String body) {
        String delivery = UUID.randomUUID().toString();
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        fixtureSql
                .asCaller(store)
                .store(List.of(new InboxArrivals.Arrival(
                        workspace.getId(),
                        IntegrationKind.fromName(
                                subject.substring(0, subject.indexOf('.')).toUpperCase(Locale.ROOT)),
                        subject,
                        delivery,
                        false,
                        details,
                        payload)));
        long id = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT id FROM provider_event WHERE delivery_key=?", Long.class, delivery));
        fixtureRows.update(
                "UPDATE provider_event SET state='LEASED',lease_epoch=1,leased_until=clock_timestamp()+interval '5 minutes' WHERE id=?",
                id);
        return new ProviderEventStore.Claimed(
                id, workspace.getId(), new ProviderEvent(subject, details, payload, Instant.now()), 1, 0, 1, null);
    }

    private boolean exists(long id) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM provider_event WHERE id=?)", Boolean.class, id));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException("Handler preparation did not finish");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
