package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Unread;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private OrganizationJobs organizations;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheSameReceiptCostWhenOtherWorkspacesMonitorOtherRepositories(
            @Autowired SqlStatementCounter statements) {
        var recipient = workspace("receipt", 20001L);
        var small = measureReceipts(statements, 1);
        // Each row policy reads the rows of the statement before.
        jdbc.update("""
                INSERT INTO workspace (slug, display_name, account_login, account_type, status)
                SELECT 'other-' || n, 'Other ' || n, 'other-' || n, 'ORG', 'ACTIVE'
                FROM generate_series(2, 1000) n
                """);
        jdbc.update("""
                    INSERT INTO connection (workspace_id, server_id, kind, credentials_associated_data, state, server_url, origin,
                                            github_installation_id, github_app_id, config)
                    SELECT id, (SELECT server_id FROM connection WHERE github_installation_id=20001), 'GITHUB', CAST(30000 + id AS text), 'ACTIVE', 'https://github.com', 'https://github.com',
                           30000 + id, 42, '{"mode":"GITHUB_APP"}'
                    FROM workspace WHERE slug LIKE 'other-%'
                """);
        jdbc.update("""
                INSERT INTO github.connected_repository (workspace_id, connection_id, server_id, native_id, name_with_owner)
                SELECT workspace_id, id, (SELECT id FROM integration_server_view WHERE type='GITHUB' AND server_url='https://github.com'), 30000 + workspace_id, 'other-' || workspace_id || '/app'
                FROM connection WHERE workspace_id IN (SELECT id FROM workspace WHERE slug LIKE 'other-%')
                """);
        // Only the owner of a table can tell the planner its size. PostgreSQL ignores ANALYZE from another role.
        PostgreSQLTestContainer.ownerJdbc()
                .execute("ANALYZE workspace, connection, github.connected_repository, gitlab.connected_project");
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

    @UnboundEntryPoint
    @Test
    void shouldStoreTheEventForEachWorkspaceAndDedupeARedeliveryInEachWhenTwoWorkspacesMonitorTheRepository() {
        Workspace first = workspace("fanout-a", 20001L);
        Workspace second = patWorkspace("fanout-b", 20002L, "https://github.com");

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20001"), "github-d-1", BODY))
                .isEqualTo(new Stored(2));
        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20001"), "github-d-1", BODY))
                .as("GitHub keeps X-GitHub-Delivery on a redelivery")
                .isEqualTo(new Stored(0));

        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = 'github-d-1'", Long.class))
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(jdbc.queryForList(
                        "SELECT source_server_url FROM provider_event WHERE delivery_key = ?",
                        String.class,
                        "github-d-1"))
                .containsExactlyInAnyOrder("https://github.com", "https://github.com");
    }

    @UnboundEntryPoint
    @Test
    void shouldHandleTheOtherCopyAndOnlyNewDeliveriesWhenOneWorkspaceReconnects() {
        var source = workspace("source", 20021L);
        var target = patWorkspace("recipient", 20022L, "https://github.com");
        long id = target.getId();
        var github = IntegrationKind.GITHUB;
        var event = issue("20021");
        assertThat(receiver.receive(github, event, "shared", BODY)).isEqualTo(new Stored(2));
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> connections.findActive(id, github).orElseThrow());

        fixtureSql
                .first()
                .bind()
                .run(() -> ConnectionFixtures.disconnect(
                        lifecycle,
                        erasures,
                        connection,
                        new ConnectionLifecycle.Cause("DISCONNECT", "SYSTEM", "test", "fanout", null),
                        strategies.require(github)));

        assertThat(jdbc.queryForMap(
                        "SELECT state, octet_length(payload) AS bytes FROM provider_event WHERE workspace_id = ? AND delivery_key = 'shared'",
                        id))
                .containsEntry("state", "DONE")
                .containsEntry("bytes", 0);
        assertThat(jdbc.queryForObject(
                        "SELECT payload FROM provider_event WHERE workspace_id = ? AND delivery_key = 'shared'",
                        byte[].class,
                        source.getId()))
                .isEqualTo(BODY);
        assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = 'shared'",
                        String.class,
                        source.getId()))
                .isEqualTo("DONE");

        fixtureSql.first().bind().run(() -> {
            ConnectionFixtures.connect(
                    lifecycle,
                    connections.findByIdAndWorkspaceId(connection.getId(), id).orElseThrow());
            monitors.saveAndFlush(connectedRepository(target, LOGIN + "/app", 20022L));
        });
        assertThat(receiver.receive(github, event, "shared", BODY)).isEqualTo(new Stored(0));
        assertThat(receiver.receive(github, event, "fresh", BODY)).isEqualTo(new Stored(2));
        assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
        assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
        assertThat(jdbc.queryForList("""
                SELECT delivery_key FROM provider_event
                WHERE workspace_id = ? AND state = 'DONE' AND attempt > 0
                """, String.class, id)).containsExactly("fresh");
    }

    @UnboundEntryPoint
    @Test
    void shouldFailWithinTheDeadlineWhenTheInboxIsBlocked() throws Exception {
        workspace("blocked", 20001L);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform()
                .start(() -> fixtureSql.write(rows -> {
                    rows.execute("LOCK TABLE provider_event IN ACCESS EXCLUSIVE MODE");
                    locked.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }));
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();

            assertThatThrownBy(() -> receiver.receive(
                            IntegrationKind.GITHUB,
                            new VerifiedEvent(
                                    "github.?.?.installation",
                                    new Installation("https://github.com", 42L, "20001", null),
                                    false,
                                    List.of()),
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

    @UnboundEntryPoint
    @Test
    void shouldRejectAnEventWhoseConnectionIsDisconnectedWhileAdmissionWaitsOnItsLifecycleLock() throws Exception {
        Workspace workspace = workspace("admission-race", 20003L);
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> connections
                        .findActive(workspace.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());
        long connectionId = Objects.requireNonNull(connection.getId());
        HeldTransaction disconnecting = fixtureSql
                .first()
                .bind()
                .call(() -> HeldTransaction.holdIn(transactions, jdbc, () -> {
                    connections.acquireLifecycleLock(connectionId, workspace.getId());
                    var current = connections
                            .findByIdAndWorkspaceId(connectionId, workspace.getId())
                            .orElseThrow();
                    ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
                    connections.saveAndFlush(current);
                }));
        var receiving = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20003"), "disconnect-race", BODY)));
        disconnecting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, workspace.getId()))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldNotPersistAWorkEventInTheSystemScopeWhenItsRepositoryIsMissing() {
        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new VerifiedEvent("github.?.?.issues", null, false, List.of()),
                        "missing-work-source",
                        BODY))
                .isEqualTo(new Unread("issues"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key = ?",
                        Integer.class,
                        "missing-work-source"))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldNotFanOutADisconnectedInstallationsEventToAnActivePatWorkspace() {
        Workspace source = workspace("inactive-source", 20004L);
        Workspace recipient = patWorkspace("pat-recipient", 20005L, "https://github.com");
        fixtureSql
                .first()
                .bind()
                .run(() -> transactions.executeWithoutResult(status -> {
                    var connection = connections
                            .findActive(source.getId(), IntegrationKind.GITHUB)
                            .orElseThrow();
                    connections.acquireLifecycleLock(Objects.requireNonNull(connection.getId()), source.getId());
                    ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
                    connections.saveAndFlush(connection);
                }));

        assertThat(receiver.receive(IntegrationKind.GITHUB, issue("20004"), "inactive-app-fanout", BODY))
                .isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id IN (?, ?)",
                        Integer.class,
                        source.getId(),
                        recipient.getId()))
                .isZero();
    }

    @UnboundEntryPoint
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

    @UnboundEntryPoint
    @Test
    void shouldRejectWorkWithoutAnInstallationBeforePatFanout() {
        Workspace recipient = patWorkspace("missing-installation", 20008L, "https://github.com");
        var refused = meters.counter(
                InboxMetricNames.WEBHOOK_REJECTED, "provider", "github", "reason", "work-event-without-source");
        double before = refused.count();

        // Such an event comes to the address of an organization, which names it.
        assertThat(fixtureSql
                        .first()
                        .bind()
                        .call(() -> receiver.receive(
                                IntegrationKind.GITHUB,
                                new VerifiedEvent(SUBJECT, null, false, List.of()),
                                "missing-installation",
                                BODY)))
                .isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, recipient.getId()))
                .isZero();
        assertThat(refused.count()).isEqualTo(before + 1);
    }

    @UnboundEntryPoint
    @Test
    void shouldSkipAConnectionDeletedWhileAdmissionWaitsWithoutLosingOtherWorkspaces() throws Exception {
        Workspace source = workspace("delete-recipient-source", 20009L);
        Workspace recipient = patWorkspace("deleted-recipient", 20010L, "https://github.com");
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> connections
                        .findActive(recipient.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = fixtureSql
                .first()
                .bind()
                .call(() -> HeldTransaction.holdIn(transactions, jdbc, () -> {
                    connections.acquireLifecycleLock(id, recipient.getId());
                    deleteConnection(recipient.getId(), id);
                }));
        var receiving = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20009"), "deleted-recipient", BODY)));
        deleting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(1));
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?",
                        Long.class,
                        "deleted-recipient"))
                .containsExactly(source.getId());
        assertThatThrownBy(() -> fixtureSql
                        .asCaller(transactions)
                        .execute(status -> connections.acquireLifecycleLock(id, recipient.getId())))
                .as("Existing lifecycle callers still require a present row")
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @UnboundEntryPoint
    @Test
    void shouldRejectFanoutWhenTheSourceInstallationIsDeletedWhileAdmissionWaits() throws Exception {
        Workspace source = workspace("deleted-app-source", 20011L);
        Workspace recipient = patWorkspace("deleted-app-pat", 20012L, "https://github.com");
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> connections
                        .findActive(source.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());
        long id = Objects.requireNonNull(connection.getId());
        HeldTransaction deleting = fixtureSql
                .first()
                .bind()
                .call(() -> HeldTransaction.holdIn(transactions, jdbc, () -> {
                    connections.acquireLifecycleLock(id, source.getId());
                    deleteConnection(source.getId(), id);
                }));
        var receiving = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20011"), "deleted-app-source", BODY)));
        deleting.commitAfter(receiving);

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(0));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id IN (?, ?)",
                        Integer.class,
                        source.getId(),
                        recipient.getId()))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveOutAWorkspaceThatLosesTheRepositoryAndResumesWhileItsConnectionsAreRead() throws Exception {
        Workspace source = workspace("resume-source", 20013L);
        Workspace resumed = patWorkspace("resumed-recipient", 20014L, "https://github.com");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", resumed.getId());
        // The receiver reads the followers first and the connections next, so this lock holds it between the two.
        HeldTransaction changing = fixtureSql
                .first()
                .bind()
                .call(() -> HeldTransaction.holdIn(transactions, jdbc, () -> {
                    jdbc.execute("LOCK TABLE connection IN ACCESS EXCLUSIVE MODE");
                    jdbc.update("DELETE FROM github.connected_repository WHERE workspace_id = ?", resumed.getId());
                    jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", resumed.getId());
                }));
        var receiving = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> receiver.receive(IntegrationKind.GITHUB, issue("20013"), "resumed-recipient", BODY)));
        changing.commitAfter(
                receiving, () -> assertThat(receiving).as("held by the lock").isNotDone());

        assertThat(receiving.get(10, TimeUnit.SECONDS)).isEqualTo(new Stored(1));
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?",
                        Long.class,
                        "resumed-recipient"))
                .containsExactly(source.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepReceivingWorkInTheOtherOrganizationAfterOneDisconnects() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long one = connected(owner, "first.example.test", 42);
        long two = connected(owner, "second.example.test", 42);
        owner.update("""
                INSERT INTO github.connected_repository (workspace_id, connection_id, server_id, native_id, name_with_owner)
                SELECT workspace_id, id, server_id, 42, 'FanOutOrg/app'
                FROM connection WHERE workspace_id IN (?,?)
                """, one, two);
        var github = IntegrationKind.GITHUB;
        var event = issue("42");
        assertThat(receiver.receive(github, event, "both", BODY)).isEqualTo(new Stored(2));
        long organization = Objects.requireNonNull(
                owner.queryForObject("SELECT organization_id FROM workspace WHERE id=?", Long.class, one));
        organizations.require(organization).bind().run(() -> {
            var connection = connections.findActive(one, github).orElseThrow();
            ConnectionFixtures.disconnect(
                    lifecycle,
                    erasures,
                    connection,
                    new ConnectionLifecycle.Cause("DISCONNECT", "SYSTEM", "test", "one-only", null),
                    strategies.require(github));
        });
        assertThat(receiver.receive(github, event, "remaining", BODY)).isEqualTo(new Stored(1));
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key='remaining'", Long.class))
                .containsExactly(two);
    }

    @UnboundEntryPoint
    @Test
    void shouldHandleAnUninstallInEachOrganizationAndIgnoreItsRedelivery() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var event = new VerifiedEvent(
                "github.?.?.installation", new Installation("https://github.com", 1L, "42", null), false, List.of());
        byte[] deleted = """
                {"action":"deleted","installation":{"id":42,"app_id":1,"target_type":"Organization",
                "account":{"id":27,"login":"FanOutOrg","type":"Organization"}},"sender":{"id":23,"login":"private"}}
                """.getBytes(StandardCharsets.UTF_8);
        var github = IntegrationKind.GITHUB;
        assertThat(receiver.receive(github, event, "before-connect", deleted)).isEqualTo(new Stored(0));
        assertThat(owner.queryForList("SELECT id FROM provider_event WHERE delivery_key='before-connect'"))
                .isEmpty();

        long one = connected(owner, "one.example.test", 1);
        long two = connected(owner, "two.example.test", 1);
        long unrelated = connected(owner, "third.example.test", 2);
        assertThat(receiver.receive(github, event, "uninstall", deleted)).isEqualTo(new Stored(2));
        assertThat(receiver.receive(github, event, "uninstall", deleted)).isEqualTo(new Stored(0));
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key='uninstall'", Long.class))
                .containsExactlyInAnyOrder(one, two);

        assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
        assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM connection WHERE github_installation_id=42 AND state='DISCONNECTED'",
                        Long.class))
                .containsExactlyInAnyOrder(one, two);
        assertThat(owner.queryForList("SELECT id FROM workspace WHERE closing_at IS NOT NULL", Long.class))
                .containsExactlyInAnyOrder(one, two);
        assertThat(owner.queryForObject("SELECT state FROM connection WHERE workspace_id=?", String.class, unrelated))
                .isEqualTo("ACTIVE");
        assertThat(receiver.receive(github, event, "after-uninstall", deleted)).isEqualTo(new Stored(0));
    }

    private static long connected(JdbcTemplate owner, String host, long app) {
        long organization = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES (?,'Course') RETURNING id", Long.class, host));
        long workspace = Objects.requireNonNull(owner.queryForObject("""
            INSERT INTO workspace(organization_id, display_name,slug,account_login,account_type,status,created_at)
            VALUES (?, 'Course','course','FanOutOrg','ORG','ACTIVE',now()) RETURNING id
            """, Long.class, organization));
        owner.update("""
            WITH server AS (
                INSERT INTO integration_server(organization_id,type,server_url,created_at)
                VALUES (?,'GITHUB','https://github.com',now()) RETURNING id
            )
            INSERT INTO connection(workspace_id,server_id,kind,credentials_associated_data,state,config,origin,
                                   server_url,github_app_id,github_installation_id,root_native_id,root_type,root_path)
            SELECT ?,id,'GITHUB',gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_APP"}',
                   'https://github.com','https://github.com',?,42,27,'ORG','FanOutOrg' FROM server
            """, organization, workspace, app);
        return workspace;
    }

    /** An event of the repository that the workspaces monitor, from one installation of our app. */
    private static VerifiedEvent issue(String installation) {
        return new VerifiedEvent(
                SUBJECT,
                new Installation("https://github.com", 42L, installation, new Work(LOGIN, "app")),
                false,
                List.of());
    }

    private Workspace patWorkspace(String slug, long nativeId, String serverUrl) {
        return fixtureSql.first().bind().call(() -> {
            Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
            var config = new GitHubPatConfig(serverUrl);
            var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            long connectionId =
                    Objects.requireNonNull(connections.saveAndFlush(connection).getId());
            jdbc.update(
                    "UPDATE connection SET server_id=? WHERE workspace_id=? AND id=?",
                    WorkspaceTestFixtures.providerOf(workspace.getId(), connectionId),
                    workspace.getId(),
                    connectionId);
            monitors.saveAndFlush(connectedRepository(workspace, LOGIN + "/app", nativeId));
            return workspace;
        });
    }

    private void deleteConnection(long workspaceId, long connectionId) {
        jdbc.update(
                "DELETE FROM github.connected_repository WHERE workspace_id = ? AND connection_id = ?",
                workspaceId,
                connectionId);
        jdbc.update("DELETE FROM connection WHERE workspace_id = ? AND id = ?", workspaceId, connectionId);
    }

    private Workspace workspace(String slug, long installation) {
        return fixtureSql.first().bind().call(() -> {
            Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.installationWorkspace(installation, LOGIN)
                            .withSlug(slug),
                    installation);
            long id = WorkspaceTestFixtures.sourceId(workspace.getId());
            jdbc.update(
                    "UPDATE connection SET github_app_id=42,server_id=? WHERE workspace_id=? AND id=?",
                    WorkspaceTestFixtures.providerOf(workspace.getId(), id),
                    workspace.getId(),
                    id);
            monitors.save(connectedRepository(
                    workspace, WorkspaceTestFixtures.sourceId(workspace.getId()), LOGIN + "/app", installation));
            return workspace;
        });
    }
}
