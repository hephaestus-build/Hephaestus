package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ErasedNamespacesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ErasedNamespaces namespaces;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private record Installed(long workspace, long connection) {}

    private Installed organization(String slug, boolean purged) {
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAccountLogin("team-login");
        workspace.setAccountType(AccountType.ORG);
        long id = Objects.requireNonNull(workspaces.saveAndFlush(workspace).getId());
        var connection = new Connection(
                id, IntegrationKind.GITHUB, ConnectedWorkspaces.configOf(ActiveConnectionFixtures.gitHubApp(1L, 1L)));
        connection.setDisplayName("team-login");
        long connectionId =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        if (purged) jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", id);
        return new Installed(id, connectionId);
    }

    /** A person's GitHub account can become an organization after an erasure selected its workspace. */
    @Test
    void shouldKeepTheNamespaceOfAnOrganizationThatAnEarlierStepSelected() {
        var selected = organization("selected-organization", true);
        var live = organization("live-organization", false);
        var pending = organization("pending-organization", true);
        jdbc.update(
                "INSERT INTO workspace_namespace_erasure_connection(connection_id,workspace_id,created_at)"
                        + " VALUES (?,?,now())",
                pending.connection(),
                pending.workspace());

        Long erased = transactions.execute(status -> {
            namespaces.erasePending(pending.workspace());
            return namespaces.eraseSelected(new TreeMap<>(Map.of(
                    selected.workspace(), List.of(selected.connection()),
                    live.workspace(), List.of(live.connection()))));
        });

        assertThat(erased).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM workspace w WHERE w.id = ? AND (w.namespace_erasure_pending_at IS NOT NULL"
                                + " OR EXISTS (SELECT 1 FROM workspace_namespace_erasure_connection p"
                                + " WHERE p.workspace_id = w.id))",
                        Long.class,
                        live.workspace()))
                .as("a live organization must not wait for an erasure at its purge")
                .isZero();
        for (var organization : List.of(selected, live, pending)) {
            assertThat(jdbc.queryForMap(
                            "SELECT w.account_login, w.namespace_erased_at IS NOT NULL AS erased, c.display_name"
                                    + " FROM workspace w JOIN connection c ON c.workspace_id = w.id WHERE w.id = ?",
                            organization.workspace()))
                    .containsEntry("account_login", "team-login")
                    .containsEntry("erased", false)
                    .containsEntry("display_name", "team-login");
        }
    }
}
