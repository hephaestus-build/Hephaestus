package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.HeldConnection;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional
class ConnectionConsumerCommandsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionCommands service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ConnectionQueries queries;

    @Autowired
    private ConnectionGrants grants;

    @Test
    void shouldRefuseAnotherWorkspacesAnswerAndRefreshTheLockedConnection() {
        var mine = activeConnection();
        var foreign = activeConnection();
        long workspaceId = mine.getWorkspace().getId();
        assertThat(service.holdAnsweringConnection(workspaceId, IntegrationKind.SLACK, foreign.getId()))
                .isEmpty();

        long version = mine.getVersion();
        jdbc.update(
                "UPDATE connection SET display_name = ?, version = version + 1 WHERE id = ? AND workspace_id = ?",
                "Updated while cached",
                mine.getId(),
                workspaceId);
        assertThat(mine.getDisplayName()).isEqualTo("Before the lock");

        var held = service.holdAnsweringConnection(workspaceId, IntegrationKind.SLACK, mine.getId())
                .orElseThrow();
        assertThat(held.getId()).isEqualTo(mine.getId());
        assertThat(held.getDisplayName()).isEqualTo("Updated while cached");
        assertThat(held.getVersion()).isEqualTo(version + 1);
        assertThat(foreign.getDisplayName()).isEqualTo("Before the lock");
    }

    @Test
    void shouldRefuseToLockAnInactiveConnectionDespiteCachedActiveState() {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspace().getId();
        jdbc.update(
                "UPDATE connection SET state = 'UNINSTALLED', version = version + 1 WHERE id = ? AND workspace_id = ?",
                mine.getId(),
                workspaceId);
        assertThat(mine.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(service.holdActiveConnection(workspaceId, IntegrationKind.SLACK))
                .isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldKeepAdministrativeAuditFieldsAndRollBackTheAuditWithTheCaller() {
        var connection = activeConnection();
        long workspaceId = connection.getWorkspace().getId();
        long actor = Objects.requireNonNull(accounts.saveAndFlush(new Account("command-" + UUID.randomUUID()))
                .getId());
        String correlation = UUID.randomUUID().toString();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var held = service.holdActiveConnection(workspaceId, IntegrationKind.SLACK)
                    .orElseThrow();
            service.recordAdministrativeChange(held, "PROJECT_SELECTION_CHANGED", actor, correlation, "ALL → SELECTED");
            var audit = jdbc.queryForMap(
                    "SELECT connection_id, from_state, to_state, actor_kind, actor_account_id, correlation_id, detail"
                            + " FROM connection_audit WHERE workspace_id = ? AND connection_id = ? AND correlation_id = ?",
                    workspaceId,
                    connection.getId(),
                    correlation);
            assertThat(audit)
                    .containsEntry("connection_id", connection.getId())
                    .containsEntry("from_state", "ACTIVE")
                    .containsEntry("to_state", "ACTIVE")
                    .containsEntry("actor_kind", "ADMIN")
                    .containsEntry("actor_account_id", actor)
                    .containsEntry("correlation_id", correlation)
                    .containsEntry("detail", "ALL → SELECTED");
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM connection_audit WHERE workspace_id = ? AND correlation_id = ?",
                        Integer.class,
                        workspaceId,
                        correlation))
                .isZero();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRefuseConsumerCommandsWithoutTheCallersTransaction() {
        var connection = activeConnection();
        long workspaceId = connection.getWorkspace().getId();
        assertThatThrownBy(() -> service.holdActiveConnection(workspaceId, IntegrationKind.SLACK))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(
                        () -> service.holdAnsweringConnection(workspaceId, IntegrationKind.SLACK, connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.fenceActiveInstallation(workspaceId, 123L))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.holdConnection(workspaceId, connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.recordAdministrativeChange(
                        connection,
                        "PROJECT_SELECTION_CHANGED",
                        0L,
                        UUID.randomUUID().toString(),
                        "ALL → SELECTED"))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.holdLifecycleLock(workspaceId, connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.findHeldConnection(workspaceId, connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.configurationInState(workspaceId, connection.getId(), IntegrationState.ACTIVE))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> service.replaceHeldConfig(connection, connection.getConfig()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldKeepTheConfigReplacementAndItsAdmissionReadInTheHeldWorkspace() {
        var connection = activeConnection();
        var foreign = activeConnection();
        long workspaceId = connection.getWorkspace().getId();
        service.holdLifecycleLock(workspaceId, connection.getId());
        var held = service.findHeldConnection(workspaceId, connection.getId()).orElseThrow();
        assertThat(service.findHeldConnection(foreign.getWorkspace().getId(), connection.getId()))
                .isEmpty();
        assertThat(service.configurationInState(workspaceId, connection.getId(), IntegrationState.ACTIVE))
                .contains(connection.getConfig());
        assertThat(service.configurationInState(
                        foreign.getWorkspace().getId(), connection.getId(), IntegrationState.ACTIVE))
                .isEmpty();
        var replacement =
                new ConnectionConfig.SlackConfig(connection.getInstanceKey(), "Updated by owner", null, Set.of());
        service.replaceHeldConfig(held, replacement);
        connections.flush();
        assertThat(queries.findReferenced(
                                new IntegrationRef(IntegrationKind.SLACK, workspaceId, null, connection.getId()))
                        .map(ConnectionQueries.ConnectionView::config))
                .contains(replacement);
        assertThat(queries.findReferenced(new IntegrationRef(
                                IntegrationKind.SLACK, foreign.getWorkspace().getId(), null, foreign.getId()))
                        .map(ConnectionQueries.ConnectionView::config))
                .contains(foreign.getConfig());
    }

    @Test
    void shouldHoldTheConnectionOfAGrantAndAnswerItsStoredVersion() {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspace().getId();
        long version = mine.getVersion();
        jdbc.update("UPDATE connection SET version = version + 1 WHERE id = ?", mine.getId());

        assertThat(grants.hold(workspaceId, mine.grant())).contains(new HeldConnection(mine.grant(), version + 1));
        assertThat(grants.holdActive(workspaceId, IntegrationKind.SLACK))
                .contains(new HeldConnection(mine.grant(), version + 1));
    }

    @Test
    void shouldRefuseTheGrantOfAnotherWorkspaceOrKind() {
        var mine = activeConnection();
        var grant = mine.grant();
        long workspaceId = mine.getWorkspace().getId();
        var foreign = activeConnection();
        var otherKind = new ConnectionGrant(
                grant.connectionId(),
                IntegrationKind.OUTLINE,
                grant.lifecycleGeneration(),
                grant.credentialGeneration());

        assertThat(grants.hold(foreign.getWorkspace().getId(), grant)).isEmpty();
        assertThat(grants.hold(workspaceId, foreign.grant())).isEmpty();
        assertThat(grants.hold(workspaceId, otherKind)).isEmpty();
        assertThat(grants.holdActive(workspaceId, IntegrationKind.OUTLINE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lifecycle_generation", "credentials_generation"})
    void shouldRefuseTheGrantAfterAReconnectOrANewCredential(String generation) {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspace().getId();
        jdbc.update("UPDATE connection SET " + generation + " = " + generation + " + 1 WHERE id = ?", mine.getId());

        assertThat(grants.hold(workspaceId, mine.grant())).isEmpty();
        var current = grants.holdActive(workspaceId, IntegrationKind.SLACK).orElseThrow();
        assertThat(current.grant()).isNotEqualTo(mine.grant());
        assertThat(grants.hold(workspaceId, current.grant())).contains(current);
    }

    @Test
    void shouldHoldNoConnectionThatEndedDespiteTheCachedActiveState() {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspace().getId();
        jdbc.update("UPDATE connection SET state = 'UNINSTALLED' WHERE id = ?", mine.getId());

        assertThat(mine.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(grants.hold(workspaceId, mine.grant())).isEmpty();
        assertThat(grants.holdActive(workspaceId, IntegrationKind.SLACK)).isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldMakeASecondWriterWaitAndThenRefuseTheEndedGrant() throws Exception {
        var mine = activeConnection();
        var grant = mine.grant();
        long workspaceId = mine.getWorkspace().getId();
        var template = new TransactionTemplate(transactions);

        // The update runs last, so only the lock of the first hold can make the second one wait.
        var first = HeldTransaction.holdIn(
                template,
                jdbc,
                () -> assertThat(grants.hold(workspaceId, grant)).isPresent(),
                () -> jdbc.update(
                        "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE id = ?",
                        mine.getId()));
        var second = CompletableFuture.supplyAsync(
                () -> Objects.requireNonNull(template.execute(status -> grants.hold(workspaceId, grant))));
        first.commitAfter(second, () -> assertThat(second).isNotDone());

        assertThat(second.get(20, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldHoldAConnectionOnlyInTheCallersTransaction() {
        var mine = activeConnection();
        long workspaceId = mine.getWorkspace().getId();

        assertThatThrownBy(() -> grants.hold(workspaceId, mine.grant()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> grants.holdActive(workspaceId, IntegrationKind.SLACK))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Connection activeConnection() {
        String suffix = UUID.randomUUID().toString();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("hold-" + suffix));
        var connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                "T-" + suffix,
                new ConnectionConfig.SlackConfig("T-" + suffix, "Engineering", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setDisplayName("Before the lock");
        return connections.saveAndFlush(connection);
    }
}
