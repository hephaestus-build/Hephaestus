package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Unread;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The receive path against PostgreSQL: its fan-out, its dedupe, and its bound on a blocked database. */
class ProviderEventReceiverIntegrationTest extends BaseIntegrationTest {

    private static final String LOGIN = "FanOutOrg";
    private static final String SUBJECT = "github." + LOGIN + ".app.issues";
    private static final byte[] BODY = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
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

    @Test
    void shouldStoreTheEventForEachWorkspaceAndDedupeARedeliveryInEachWhenTwoWorkspacesMonitorTheRepository() {
        Workspace first = workspace("fanout-a", 20001L);
        Workspace second = patWorkspace("fanout-b", 20002L, "https://github.com");

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new VerifiedEvent(
                                SUBJECT,
                                issue("20001").sender(),
                                false,
                                Map.of(ProviderEvent.SOURCE_SERVER_URL, "https://untrusted.example.test")),
                        "github-d-1",
                        BODY))
                .isEqualTo(new Stored(2));
        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20001"), "github-d-1", BODY))
                .as("GitHub keeps X-GitHub-Delivery on a redelivery")
                .isEqualTo(new Stored(0));

        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = 'github-d-1'", Long.class))
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(jdbc.queryForList(
                        "SELECT headers->>? FROM provider_event WHERE delivery_key = ?",
                        String.class,
                        ProviderEvent.SOURCE_SERVER_URL,
                        "github-d-1"))
                .containsExactlyInAnyOrder("https://github.com", "https://github.com");
    }

    @Test
    void shouldFailWithinTheDeadlineWhenTheInboxIsBlocked() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform().start(() -> {
            try (Connection connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LOCK TABLE provider_event IN ACCESS EXCLUSIVE MODE");
                }
                locked.countDown();
                release.await(30, TimeUnit.SECONDS);
                connection.rollback();
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();

            assertThatThrownBy(() -> receiver.receive(
                            IntegrationKind.GITHUB,
                            new VerifiedEvent(
                                    "github.?.?.installation",
                                    new Installation("https://github.com", "20001", null),
                                    false,
                                    Map.of()),
                            "github-blocked",
                            BODY))
                    .isInstanceOf(DataAccessException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("inside Slack's 3-second response window")
                    .isLessThan(Duration.ofMillis(2800));
        } finally {
            release.countDown();
            holder.join(Duration.ofSeconds(10));
        }
    }

    @Test
    void shouldRejectAnEventWhoseConnectionIsDisconnectedWhileAdmissionWaitsOnItsLifecycleLock() throws Exception {
        Workspace workspace = workspace("admission-race", 20003L);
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
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20003"), "disconnect-race", BODY));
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
                        "missing-work-source",
                        BODY))
                .isEqualTo(new Unread("issues"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key = ?",
                        Integer.class,
                        "missing-work-source"))
                .isZero();
    }

    @Test
    void shouldNotFanOutADisconnectedInstallationsEventToAnActivePatWorkspace() {
        Workspace source = workspace("inactive-source", 20004L);
        Workspace recipient = patWorkspace("pat-recipient", 20005L, "https://github.com");
        transactions.executeWithoutResult(status -> {
            var connection = connections
                    .findActive(source.getId(), IntegrationKind.GITHUB)
                    .orElseThrow();
            connections.acquireLifecycleLock(Objects.requireNonNull(connection.getId()), source.getId());
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(connection);
        });

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20004"), "inactive-app-fanout", BODY))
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
        workspace("github-source", 20006L);
        Workspace foreign = patWorkspace("foreign-pat", 20007L, "https://github.other.test");

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20006"), "github-origin-fence", BODY))
                .isEqualTo(new Stored(1));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, foreign.getId()))
                .isZero();
    }

    @Test
    void shouldRejectWorkWithoutAnInstallationBeforePatFanout() {
        Workspace recipient = patWorkspace("missing-installation", 20008L, "https://github.com");
        var refused = meters.counter(
                InboxMetricNames.WEBHOOK_REJECTED, "provider", "github", "reason", "work-event-without-source");
        double before = refused.count();

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new VerifiedEvent(SUBJECT, null, false, Map.of()),
                        "missing-installation",
                        BODY))
                .isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, recipient.getId()))
                .isZero();
        assertThat(refused.count()).isEqualTo(before + 1);
    }

    @Test
    void shouldSkipAConnectionDeletedWhileAdmissionWaitsWithoutLosingOtherWorkspaces() throws Exception {
        Workspace source = workspace("delete-recipient-source", 20009L);
        Workspace recipient = patWorkspace("deleted-recipient", 20010L, "https://github.com");
        var connection = connections
                .findActive(recipient.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, recipient.getId());
            jdbc.update("DELETE FROM connection WHERE id = ? AND workspace_id = ?", id, recipient.getId());
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20009"), "deleted-recipient", BODY));
        deleting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(1));
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?",
                        Long.class,
                        "deleted-recipient"))
                .containsExactly(source.getId());
        assertThatThrownBy(
                        () -> transactions.execute(status -> connections.acquireLifecycleLock(id, recipient.getId())))
                .as("Existing lifecycle callers still require a present row")
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void shouldRejectFanoutWhenTheSourceInstallationIsDeletedWhileAdmissionWaits() throws Exception {
        Workspace source = workspace("deleted-app-source", 20011L);
        Workspace recipient = patWorkspace("deleted-app-pat", 20012L, "https://github.com");
        var connection =
                connections.findActive(source.getId(), IntegrationKind.GITHUB).orElseThrow();
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, source.getId());
            jdbc.update("DELETE FROM connection WHERE id = ? AND workspace_id = ?", id, source.getId());
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20011"), "deleted-app-source", BODY));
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
    void shouldLeaveOutAWorkspaceThatLosesTheRepositoryAndResumesWhileItsConnectionsAreRead() throws Exception {
        Workspace source = workspace("resume-source", 20013L);
        Workspace resumed = patWorkspace("resumed-recipient", 20014L, "https://github.com");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", resumed.getId());
        // The receiver reads the followers first and the connections next, so this lock holds it between the two.
        HeldTransaction changing = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.execute("LOCK TABLE connection IN ACCESS EXCLUSIVE MODE");
            jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id = ?", resumed.getId());
            jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", resumed.getId());
        });
        var receiving = CompletableFuture.supplyAsync(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20013"), "resumed-recipient", BODY));
        changing.commitAfter(
                receiving, () -> assertThat(receiving).as("held by the lock").isNotDone());

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(1));
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?",
                        Long.class,
                        "resumed-recipient"))
                .containsExactly(source.getId());
    }

    /** An event of the repository that the workspaces monitor, from one installation of our app. */
    private static VerifiedEvent issue(String installation) {
        return new VerifiedEvent(
                SUBJECT,
                new Installation("https://github.com", installation, new Work(LOGIN, "app")),
                false,
                Map.of(GitHubSubjectKeyDeriver.INSTALLATION_ID, installation));
    }

    private Workspace patWorkspace(String slug, long nativeId, String serverUrl) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
        var config = new GitHubPatConfig(serverUrl);
        var connection = new de.tum.cit.aet.hephaestus.connections.connection.Connection(
                workspace.getId(), IntegrationKind.GITHUB, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, LOGIN + "/app", nativeId));
        return workspace;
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
}
