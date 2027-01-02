package de.tum.cit.aet.hephaestus.context.connections.connection.audit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ConnectionAuditRepositoryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionAuditRepository audits;

    @Autowired
    private ConnectionChangeLogWriter history;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ConnectionAuditRetentionJob retention;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @UnboundEntryPoint
    @Test
    void shouldRemoveTheActorOfEveryWorkspacesConnectionAuditAfterItsRetention() {
        var owner = persistUser("retention-owner");
        Workspace first = createWorkspace("retention-first", "First", "retention-first", AccountType.ORG, owner);
        Workspace second = createWorkspace("retention-second", "Second", "retention-second", AccountType.ORG, owner);
        Connection firstConnection = connection(first, "TRETAIN1");
        Connection secondConnection = connection(second, "TRETAIN2");
        long expired = OrganizationJobs.workspace(first.getId())
                .call(() -> recordedDaysAgo(
                        event(firstConnection, "INSTALL_BIND", "install-bind-1", "Bound by an admin"),
                        ConnectionAuditRetentionJob.RETENTION_DAYS + 1));
        long otherExpired = OrganizationJobs.workspace(second.getId())
                .call(() -> recordedDaysAgo(
                        event(secondConnection, "DISCONNECT", "disconnect-2", "Left by an admin"),
                        ConnectionAuditRetentionJob.RETENTION_DAYS + 1));
        long inside = OrganizationJobs.workspace(first.getId())
                .call(() -> recordedDaysAgo(
                        event(firstConnection, "PAT_ROTATED", "rotated-1", "Rotated by an admin"),
                        ConnectionAuditRetentionJob.RETENTION_DAYS - 1));
        // An admin's own action names the admin's account.
        OrganizationJobs.workspace(first.getId())
                .run(() -> fixtureRows.update(
                        "UPDATE connection_audit SET actor_account_id=? WHERE id IN (?,?)",
                        accountId(owner),
                        expired,
                        inside));

        ScheduledLocks.free(jdbc, ConnectionAuditRetentionJob.class, "sweep");
        retention.sweep();

        OrganizationJobs.workspace(first.getId()).run(() -> {
            assertThat(fixtureRows.queryForList(
                            "SELECT id||':'||coalesce(actor_ref,'-')||':'||coalesce(detail,'-')||':'||actor_kind"
                                    + " FROM connection_audit WHERE id IN (?,?,?)",
                            String.class,
                            expired,
                            otherExpired,
                            inside))
                    .containsExactlyInAnyOrder(
                            expired + ":-:-:ADMIN", inside + ":retention-owner:Rotated by an admin:ADMIN");

            assertThat(fixtureRows.queryForList(
                            "SELECT id FROM connection_audit WHERE actor_account_id=? AND id IN (?,?)",
                            Long.class,
                            accountId(owner),
                            expired,
                            inside))
                    .containsExactly(inside);
        });
        OrganizationJobs.workspace(second.getId())
                .run(() -> assertThat(fixtureRows.queryForObject(
                                "SELECT coalesce(actor_ref,'-')||':'||coalesce(detail,'-')||':'||actor_kind FROM connection_audit WHERE id=?",
                                String.class,
                                otherExpired))
                        .isEqualTo("-:-:ADMIN"));
    }

    /** The row stores names, so only this test says that the table takes a new state of a connection. */
    @ParameterizedTest
    @EnumSource(ConnectionState.class)
    void shouldRecordEveryStateOfAConnection(ConnectionState state) {
        var owner = persistUser("states-owner");
        Workspace workspace = createWorkspace("states", "States", "states", AccountType.ORG, owner);
        Connection connection = connection(workspace, "TSTATES");
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> history.record(
                                connection,
                                state,
                                state,
                                Cause.byAccount("CHANGED", "ADMIN", accountId(owner), "c-1", "Why"))));

        OrganizationJobs.workspace(workspace.getId())
                .run(() -> assertThat(fixtureRows.queryForMap(
                                "SELECT connection_id, from_state, to_state, actor_kind, actor_account_id, detail"
                                        + " FROM connection_audit WHERE workspace_id = ?",
                                workspace.getId()))
                        .containsEntry("connection_id", connection.getId())
                        .containsEntry("from_state", state.name())
                        .containsEntry("to_state", state.name())
                        .containsEntry("actor_kind", "ADMIN")
                        .containsEntry("actor_account_id", accountId(owner))
                        .containsEntry("detail", "Why"));
    }

    /** A stored row keeps the name of a state that no connection has now, so a check without that name stops an upgrade. */
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "SUSPENDED"})
    void shouldStillAcceptTheEarlierStatesOfAConnection(String state) {
        var owner = persistUser("earlier-owner");
        Workspace workspace = createWorkspace("earlier", "Earlier", "earlier", AccountType.ORG, owner);
        Connection connection = connection(workspace, "TEARLIER");

        OrganizationJobs.workspace(workspace.getId())
                .run(() -> audits.save(new ConnectionAudit(
                        connection.getWorkspaceId(),
                        connection.getId(),
                        "CHANGED",
                        state,
                        state,
                        "SYSTEM",
                        null,
                        "c-1",
                        null)));

        OrganizationJobs.workspace(workspace.getId())
                .run(() -> assertThat(fixtureRows.queryForMap(
                                "SELECT from_state, to_state FROM connection_audit WHERE workspace_id = ?",
                                workspace.getId()))
                        .containsEntry("from_state", state)
                        .containsEntry("to_state", state));
    }

    private ConnectionAudit event(Connection connection, String type, String correlationId, String detail) {
        return fixtureSql
                .asCaller(audits)
                .save(new ConnectionAudit(
                        connection.getWorkspaceId(),
                        connection.getId(),
                        type,
                        null,
                        "ACTIVE",
                        "ADMIN",
                        "retention-owner",
                        correlationId,
                        detail));
    }

    private long recordedDaysAgo(ConnectionAudit audit, int days) {
        long id = Objects.requireNonNull(audit.getId());
        fixtureRows.update(
                "UPDATE connection_audit SET occurred_at = now() - make_interval(days => ?) WHERE id = ?", days, id);
        return id;
    }

    private Connection connection(Workspace workspace, String teamId) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> fixtureSql
                        .asCaller(connections)
                        .saveAndFlush(
                                ConnectionFixtures.slack(workspace.getId(), new SlackConfig(teamId, teamId, null))));
    }
}
