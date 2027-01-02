package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.BindingGenerations.ActiveBinding;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional("fixtureTransactionManager")
class ConnectionConsumerCommandsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionChangeLogWriter service;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private InstallationConnections installations;

    @Autowired
    private ConnectionLocks locks;

    @Autowired
    private BindingGenerations authorizations;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        service = fixtureSql.asWorkspaceCaller(service);
        installations = fixtureSql.asWorkspaceCaller(installations);
        locks = fixtureSql.asWorkspaceCaller(locks);
        authorizations = fixtureSql.asWorkspaceCaller(authorizations);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRefuseConsumerCommandsWithoutTheCallersTransaction() {
        var connection = activeConnection();
        long workspaceId = connection.getWorkspaceId();
        assertThatThrownBy(() -> installations.fenceActiveInstallation(workspaceId, connection.getId(), 123L))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() ->
                        installations.renameInstallation(workspaceId, connection.fencingToken(), 123L, null, "new"))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.holdLifecycleLock(workspaceId, connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldHoldTheConnectionOfAGrantAndAnswerItsStoredVersion() {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        long version = mine.getVersion();
        fixtureRows.update("UPDATE connection SET version = version + 1 WHERE id = ?", mine.getId());

        assertThat(locks.hold(workspaceId, mine.fencingToken()))
                .contains(new LockedConnection(mine.fencingToken(), version + 1));
        assertThat(locks.holdActive(workspaceId, IntegrationKind.SLACK))
                .contains(new LockedConnection(mine.fencingToken(), version + 1));
    }

    @Test
    void shouldRefuseTheGrantOfAnotherWorkspaceOrKind() {
        var mine = selectedConnection();
        var grant = mine.fencingToken();
        long workspaceId = mine.getWorkspaceId();
        var foreign = activeConnection();
        var otherKind = new ConnectionFencingToken(
                grant.connectionId(),
                IntegrationKind.OUTLINE,
                grant.lifecycleGeneration(),
                grant.credentialGeneration());

        assertThat(locks.hold(foreign.getWorkspaceId(), grant)).isEmpty();
        assertThat(locks.hold(workspaceId, foreign.fencingToken())).isEmpty();
        assertThat(locks.hold(workspaceId, otherKind)).isEmpty();
        assertThat(locks.share(workspaceId, grant)).isTrue();
        assertThat(locks.share(foreign.getWorkspaceId(), grant)).isFalse();
        assertThat(locks.share(workspaceId, foreign.fencingToken())).isFalse();
        assertThat(locks.share(workspaceId, otherKind)).isFalse();
        assertThat(locks.holdActive(workspaceId, IntegrationKind.OUTLINE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lifecycle_generation", "credentials_generation"})
    void shouldRefuseTheGrantAfterAReconnectOrANewCredential(String generation) {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        fixtureRows.update(
                "UPDATE connection SET " + generation + " = " + generation + " + 1 WHERE id = ?", mine.getId());

        assertThat(locks.hold(workspaceId, mine.fencingToken())).isEmpty();
        assertThat(locks.share(workspaceId, mine.fencingToken())).isFalse();
        assertThat(installations.renameInstallation(workspaceId, mine.fencingToken(), 123L, null, "new"))
                .isFalse();
        var current = locks.holdActive(workspaceId, IntegrationKind.SLACK).orElseThrow();
        assertThat(current.fencingToken()).isNotEqualTo(mine.fencingToken());
        assertThat(locks.hold(workspaceId, current.fencingToken())).contains(current);
    }

    @Test
    void shouldHoldNoConnectionThatEndedDespiteTheCachedActiveState() {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        fixtureRows.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", mine.getId());

        assertThat(mine.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(locks.hold(workspaceId, mine.fencingToken())).isEmpty();
        assertThat(locks.share(workspaceId, mine.fencingToken())).isFalse();
        assertThat(locks.shareActive(workspaceId, mine.getId())).isFalse();
        assertThat(locks.holdActive(workspaceId, IntegrationKind.SLACK)).isEmpty();
    }

    /** The writer knows only the number. An end of the connection waits for it, and other work of the workspace does not. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldMakeTheEndOfAConnectionWaitForAWriterThatSharesItByNumber() throws Exception {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspaceId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());
        long other = activeConnection().getWorkspaceId();
        assertThat(fixtureSql.transactionsOf(other).<Boolean>execute(status -> locks.shareActive(other, mine.getId())))
                .as("the connection of another workspace")
                .isFalse();

        var writer = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> assertThat(locks.shareActive(workspaceId, mine.getId())).isTrue());
        var ending = CompletableFuture.runAsync(OrganizationJobs.capture(() -> template.executeWithoutResult(status ->
                fixtureRows.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", mine.getId()))));

        writer.commitAfter(ending, () -> {
            assertThat(ending).isNotDone();
            assertThat(lockable(template, "workspace", workspaceId, "FOR UPDATE"))
                    .isTrue();
        });

        ending.get(20, TimeUnit.SECONDS);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldMakeASecondWriterWaitAndThenRefuseTheEndedGrant() throws Exception {
        var mine = activeConnection();
        var grant = mine.fencingToken();
        long workspaceId = mine.getWorkspaceId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        // The update runs last, so only the lock of the first hold can make the second one wait.
        var first = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> assertThat(locks.hold(workspaceId, grant)).isPresent(),
                () -> fixtureRows.update(
                        "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE id = ?",
                        mine.getId()));
        var second = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> Objects.requireNonNull(template.execute(status -> locks.hold(workspaceId, grant)))));
        first.commitAfter(second, () -> assertThat(second).isNotDone());

        assertThat(second.get(20, TimeUnit.SECONDS)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldShareTheWorkspaceBeforeItWaitsForTheConnection(boolean namesAGrant) throws Exception {
        var mine = activeConnection();
        var grant = mine.fencingToken();
        long workspaceId = mine.getWorkspaceId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        var ending = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> fixtureRows.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", mine.getId()));
        var writer = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() ->
                Objects.requireNonNull(template.execute(status -> namesAGrant
                        ? locks.hold(workspaceId, grant)
                        : locks.holdActive(workspaceId, IntegrationKind.SLACK)))));
        ending.commitAfter(writer, () -> {
            assertThat(writer).isNotDone();
            // Another writer can share the workspace, and nobody can change it.
            assertThat(lockable(template, "workspace", workspaceId, "FOR SHARE"))
                    .isTrue();
            assertThat(lockable(template, "workspace", workspaceId, "FOR NO KEY UPDATE"))
                    .isFalse();
        });

        assertThat(writer.get(20, TimeUnit.SECONDS)).isPresent();
    }

    private boolean lockable(TransactionTemplate template, String table, long id, String mode) {
        return !Objects.requireNonNull(template.execute(status -> fixtureRows.queryForList(
                        "SELECT id FROM " + table + " WHERE id = ? " + mode + " SKIP LOCKED", id)))
                .isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldLetTwoWritersShareAConnectionAndMakeAChangeWaitForThem() throws Exception {
        var mine = activeConnection();
        var grant = mine.fencingToken();
        long workspaceId = mine.getWorkspaceId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        var writer = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> assertThat(locks.share(workspaceId, grant)).isTrue());
        var otherWriter = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> Objects.requireNonNull(template.execute(status -> locks.share(workspaceId, grant)))));
        assertThat(otherWriter.get(20, TimeUnit.SECONDS)).isTrue();
        var change = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> Objects.requireNonNull(template.execute(status -> locks.hold(workspaceId, grant)))));
        writer.commitAfter(change, () -> assertThat(change).isNotDone());

        assertThat(change.get(20, TimeUnit.SECONDS)).isPresent();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldHoldAConnectionOnlyInTheCallersTransaction() {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspaceId();

        assertThatThrownBy(() -> locks.hold(workspaceId, mine.fencingToken()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> locks.share(workspaceId, mine.fencingToken()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> locks.holdActive(workspaceId, IntegrationKind.SLACK))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> locks.tryShare(workspaceId, mine.fencingToken()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> locks.shareStored(workspaceId, IntegrationKind.SLACK, providerAccountId(mine)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldAdmitOnlyChangesOfStoredDataWhileTheWorkspaceIsSuspended() {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        assertThat(locks.share(workspaceId, mine.fencingToken())).isFalse();
        assertThat(locks.tryShare(workspaceId, mine.fencingToken())).isFalse();
        assertThat(locks.shareStored(workspaceId, IntegrationKind.SLACK, providerAccountId(mine)))
                .isTrue();
    }

    @Test
    void shouldAdmitOnlyChangesOfStoredDataUntilARemovedConnectionIsErased() {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        var grant = mine.fencingToken();
        fixtureRows.update(
                "UPDATE connection SET state = 'DISCONNECTED', erase_after = now() + interval '7 days' WHERE id = ?",
                mine.getId());

        assertThat(locks.share(workspaceId, grant)).isFalse();
        assertThat(locks.shareStored(workspaceId, IntegrationKind.SLACK, providerAccountId(mine)))
                .isTrue();
        assertThat(locks.shareStored(workspaceId, IntegrationKind.SLACK, "T-other"))
                .isFalse();
        assertThat(locks.shareStored(
                        activeConnection().getWorkspaceId(), IntegrationKind.SLACK, providerAccountId(mine)))
                .isFalse();

        fixtureRows.update("UPDATE connection SET erase_after = NULL WHERE id = ?", mine.getId());

        assertThat(locks.shareStored(workspaceId, IntegrationKind.SLACK, providerAccountId(mine)))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"workspace", "connection"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRefuseWithoutAWaitWhileAnotherTransactionHoldsTheRow(String table) throws Exception {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspaceId();
        long held = table.equals("workspace") ? workspaceId : mine.getId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        var ending = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> fixtureRows.queryForList("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", held));
        var writer = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() ->
                Objects.requireNonNull(template.execute(status -> locks.tryShare(workspaceId, mine.fencingToken())))));
        try {
            assertThat(writer.get(20, TimeUnit.SECONDS)).isFalse();
        } finally {
            ending.commitAfter(writer);
        }
        assertThat(template.<Boolean>execute(status -> locks.tryShare(workspaceId, mine.fencingToken())))
                .isTrue();
    }

    /** A disconnect locks the workspace and then the connection. A new row of the writer refers to the workspace. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldLetAWriterFinishWhenADisconnectBeginsDuringItsWrite(boolean stored) throws Exception {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspaceId();
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        var writer = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> assertThat(
                                stored
                                        ? locks.shareStored(workspaceId, IntegrationKind.SLACK, providerAccountId(mine))
                                        : locks.share(workspaceId, mine.fencingToken()))
                        .isTrue(),
                () -> fixtureRows.queryForList("SELECT id FROM workspace WHERE id = ? FOR KEY SHARE", workspaceId));
        var disconnect =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> template.executeWithoutResult(status -> {
                    fixtureRows.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspaceId);
                    fixtureRows.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", mine.getId());
                })));

        writer.commitAfter(disconnect, () -> {
            assertThat(disconnect).isNotDone();
            // The disconnect waits for the workspace, so only these two show the lock on the connection.
            assertThat(lockable(template, "connection", mine.getId(), "FOR SHARE"))
                    .isTrue();
            assertThat(lockable(template, "connection", mine.getId(), "FOR NO KEY UPDATE"))
                    .isFalse();
        });

        disconnect.get(20, TimeUnit.SECONDS);
    }

    @Test
    void shouldHoldTheAuthorizationOnlyOfTheActiveConnectionOfThisWorkspace() {
        var mine = selectedConnection();
        long workspaceId = mine.getWorkspaceId();
        long id = Objects.requireNonNull(mine.getId());
        long otherWorkspace = activeConnection().getWorkspaceId();

        assertThat(authorizations.holdActive(workspaceId, id))
                .isInstanceOfSatisfying(
                        Hold.Held.class,
                        held -> assertThat(held.value())
                                .isEqualTo(
                                        new ActiveBinding(providerAccountId(mine), storedAuthorizationGeneration(id))));
        assertThat(authorizations.holdActive(otherWorkspace, id)).isInstanceOf(Hold.Missing.class);

        fixtureRows.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", id);
        assertThat(authorizations.holdActive(workspaceId, id)).isInstanceOf(Hold.Missing.class);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldAnswerBusyWithoutAWaitWhileAWriterHoldsTheConnection() throws Exception {
        var mine = activeConnection();
        long id = Objects.requireNonNull(mine.getId());
        var template = fixtureSql.transactionsOf(mine.getWorkspaceId());

        var writer = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> fixtureRows.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", id));
        var reader = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> Objects.requireNonNull(
                template.execute(status -> authorizations.holdActive(mine.getWorkspaceId(), id)))));
        try {
            assertThat(reader.get(20, TimeUnit.SECONDS)).isInstanceOf(Hold.Busy.class);
        } finally {
            writer.commitAfter(reader);
        }
    }

    private long storedAuthorizationGeneration(long id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT authorization_generation FROM connection WHERE id = ?", Long.class, id));
    }

    private static String providerAccountId(Connection connection) {
        return Objects.requireNonNull(connection.getProviderAccountId());
    }

    /** A connection whose workspace the transaction of the test carries from here on. */
    private Connection selectedConnection() {
        var connection = activeConnection();
        owners.ofWorkspaceJob(connection.getWorkspaceId());
        return connection;
    }

    private Connection activeConnection() {
        String suffix = UUID.randomUUID().toString();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("hold-" + suffix));
        var connection =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-" + suffix, "Engineering", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setDisplayName("Before the lock");
        return connections.saveAndFlush(connection);
    }
}
