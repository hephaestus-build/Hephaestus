package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Unread;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** The receive path against PostgreSQL: its fan-out, its dedupe, and its bound on a blocked database. */
@ResourceLock(value = OwnInbox.GITHUB_WEBHOOKS, mode = ResourceAccessMode.READ)
class ProviderEventReceiverIntegrationTest extends BaseIntegrationTest {

    private static final byte[] BODY = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);

    private final String login = Unique.name("FanOutOrg");
    private final String subject = "github." + login + ".app.issues";
    private final long installation = Unique.id();
    private final String delivery = Unique.name("delivery");

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ConnectionRepository connections;

    @OwnSpy
    private ConnectionQueries connectionReads;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldStoreTheEventForEachWorkspaceAndDedupeARedeliveryInEachWhenTwoWorkspacesMonitorTheRepository() {
        Workspace first = workspace("fanout-a", installation);
        Workspace second = patWorkspace("fanout-b", "https://github.com");

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new VerifiedEvent(
                                subject,
                                issue(installation).sender(),
                                false,
                                Map.of(ProviderEvent.SOURCE_SERVER_URL, "https://untrusted.example.test")),
                        delivery,
                        BODY))
                .isEqualTo(new Stored(2));
        assertThat(receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY))
                .as("GitHub keeps X-GitHub-Delivery on a redelivery")
                .isEqualTo(new Stored(0));

        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?", Long.class, delivery))
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(jdbc.queryForList(
                        "SELECT headers->>? FROM provider_event WHERE delivery_key = ?",
                        String.class,
                        ProviderEvent.SOURCE_SERVER_URL,
                        delivery))
                .containsExactlyInAnyOrder("https://github.com", "https://github.com");
    }

    @Test
    void shouldFailWithinTheDeadlineWhenTheInboxIsBlocked() throws Exception {
        Workspace workspace = workspace("blocked", installation);
        // An open transaction stores the same delivery, so the insert of the receiver waits for its end.
        var blocking = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(store.store(List.of(new Arrival(
                                workspace.getId(), IntegrationKind.GITHUB, subject, delivery, false, Map.of(), BODY))))
                        .isOne());
        try {
            long start = System.nanoTime();

            assertThatThrownBy(() -> receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY))
                    .isInstanceOf(DataAccessException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("inside Slack's 3-second response window")
                    .isLessThan(Duration.ofMillis(2800));
        } finally {
            blocking.commitAfter(CompletableFuture.completedFuture(null));
        }
    }

    @Test
    void shouldRejectAnEventWhoseConnectionIsDisconnectedWhileAdmissionWaitsOnItsLifecycleLock() throws Exception {
        Workspace workspace = workspace("admission-race", installation);
        var connection = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        long connectionId = Objects.requireNonNull(connection.getId());
        HeldTransaction disconnecting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(connectionId, workspace.getId());
            var current = connections
                    .findByIdAndWorkspaceId(connectionId, workspace.getId())
                    .orElseThrow();
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(current);
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY),
                Thread::startVirtualThread);
        disconnecting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, workspace.getId()))
                .isZero();
    }

    @Test
    void shouldNotPersistAWorkEventInTheSystemScopeWhenItsRepositoryIsMissing() {
        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new VerifiedEvent("github.?.?.issues", null, false, Map.of()),
                        delivery,
                        BODY))
                .isEqualTo(new Unread("issues"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key = ?", Integer.class, delivery))
                .isZero();
    }

    @Test
    void shouldNotFanOutADisconnectedInstallationsEventToAnActivePatWorkspace() {
        Workspace source = workspace("inactive-source", installation);
        Workspace recipient = patWorkspace("pat-recipient", "https://github.com");
        transactions.executeWithoutResult(status -> {
            var connection = connections
                    .findActive(source.getId(), IntegrationKind.GITHUB)
                    .orElseThrow();
            connections.acquireLifecycleLock(Objects.requireNonNull(connection.getId()), source.getId());
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(connection);
        });

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY))
                .isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id IN (?, ?)",
                        Integer.class,
                        source.getId(),
                        recipient.getId()))
                .isZero();
    }

    @Test
    void shouldNotRouteAGithubComEventToAnotherServersSameNamedPatRepository() {
        workspace("github-source", installation);
        Workspace foreign = patWorkspace("foreign-pat", "https://github.other.test");

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY))
                .isEqualTo(new Stored(1));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, foreign.getId()))
                .isZero();
    }

    @Test
    void shouldRejectWorkWithoutAnInstallationBeforePatFanout() {
        Workspace recipient = patWorkspace("missing-installation", "https://github.com");
        var meters = new SimpleMeterRegistry();
        var receiver = new ProviderEventReceiver(
                store,
                context.getBean(InboxArrivals.class),
                context.getBean(ProviderEventHandlerResolver.class),
                context.getBean(ConnectionLookup.class),
                meters,
                context.getBean(EventTraceContext.class),
                transactions,
                context
                        .<ProviderEventAdmission<?>>getBeanProvider(
                                ResolvableType.forClass(ProviderEventAdmission.class))
                        .stream()
                        .toList());
        try {
            assertThat(receiver.receive(
                            IntegrationKind.GITHUB, new VerifiedEvent(subject, null, false, Map.of()), delivery, BODY))
                    .isEqualTo(new Stored(0));
        } finally {
            receiver.close();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, recipient.getId()))
                .isZero();
        assertThat(meters.get(InboxMetricNames.WEBHOOK_REJECTED)
                        .tags("provider", "github", "reason", "work-event-without-source")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldSkipAConnectionDeletedWhileAdmissionWaitsWithoutLosingOtherWorkspaces() throws Exception {
        Workspace source = workspace("delete-recipient-source", installation);
        Workspace recipient = patWorkspace("deleted-recipient", "https://github.com");
        var connection = connections
                .findActive(recipient.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, recipient.getId());
            jdbc.update("DELETE FROM connection WHERE id = ? AND workspace_id = ?", id, recipient.getId());
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY),
                Thread::startVirtualThread);
        deleting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(1));
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?", Long.class, delivery))
                .containsExactly(source.getId());
        assertThatThrownBy(
                        () -> transactions.execute(status -> connections.acquireLifecycleLock(id, recipient.getId())))
                .as("Existing lifecycle callers still require a present row")
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void shouldRejectFanoutWhenTheSourceInstallationIsDeletedWhileAdmissionWaits() throws Exception {
        Workspace source = workspace("deleted-app-source", installation);
        Workspace recipient = patWorkspace("deleted-app-pat", "https://github.com");
        var connection =
                connections.findActive(source.getId(), IntegrationKind.GITHUB).orElseThrow();
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, source.getId());
            jdbc.update("DELETE FROM connection WHERE id = ? AND workspace_id = ?", id, source.getId());
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY),
                Thread::startVirtualThread);
        deleting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id IN (?, ?)",
                        Integer.class,
                        source.getId(),
                        recipient.getId()))
                .isZero();
    }

    @Test
    void shouldLeaveOutAWorkspaceThatLosesTheRepositoryAndResumesWhileItsConnectionsAreRead() {
        Workspace source = workspace("resume-source", installation);
        Workspace resumed = patWorkspace("resumed-recipient", "https://github.com");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", resumed.getId());
        var change = new TransactionTemplate(
                Objects.requireNonNull(transactions.getTransactionManager()),
                new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        var changed = new AtomicBoolean();
        // The receiver reads the followers first and the connections of each next, so this is between the two.
        doAnswer(call -> {
                    if (changed.compareAndSet(false, true))
                        change.executeWithoutResult(status -> {
                            jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id = ?", resumed.getId());
                            jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", resumed.getId());
                        });
                    return OwnDoubles.real(call);
                })
                .when(connectionReads)
                .findByWorkspaceId(resumed.getId());

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue(installation), delivery, BODY))
                .isEqualTo(new Stored(1));

        assertThat(changed).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?", Long.class, delivery))
                .containsExactly(source.getId());
    }

    /** An event of the repository that the workspaces monitor, from one installation of our app. */
    private VerifiedEvent issue(long installation) {
        return new VerifiedEvent(
                subject,
                new Installation("https://github.com", Long.toString(installation), new Work(login, "app")),
                false,
                Map.of(GitHubSubjectKeyDeriver.INSTALLATION_ID, Long.toString(installation)));
    }

    private Workspace patWorkspace(String slug, String serverUrl) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name(slug)));
        var config = new GitHubPatConfig(serverUrl);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, login + "/app", Unique.id()));
        return workspace;
    }

    private Workspace workspace(String slug, long installation) {
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, login).withSlug(Unique.name(slug)),
                installation);
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNativeId(installation);
        monitor.setNameWithOwner(login + "/app");
        monitors.save(monitor);
        return workspace;
    }
}
