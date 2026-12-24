package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class InstallationConnectionRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private InstallationConnectionRepository installations;

    @Autowired
    private InstallationConnections activeInstallations;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadOnlyTheActiveInstallationFenceWithAnIndexedGenericPlan() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("installation-" + UUID.randomUUID()));
        long installationId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);

        var read = statements.measure(() ->
                installations.findActiveInstallationSnapshot(installationId).orElseThrow());
        var captured = read.value();

        assertThat(captured.connectionId()).isEqualTo(connection.getId());
        assertThat(captured.workspaceId()).isEqualTo(workspace.getId());
        assertThat(captured.lifecycleGeneration()).isEqualTo(connection.getLifecycleGeneration());
        assertThat(captured.version()).isEqualTo(connection.getVersion());
        assertThat(read.sql()).singleElement().asString().doesNotContain("credentials");
        assertThat(plans.fullScans(read.sql())).isEmpty();
        // Two unique indexes hold the installation. On a table this small, the planner can take either one.
        assertThat(plans.indexScans(read.sql()))
                .singleElement()
                .satisfies(scan -> assertThat(scan.condition()).contains("github_installation_id"));
    }

    @Test
    void shouldFindNoInstallationWhileItsWorkspaceIsSuspended() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("installation-" + UUID.randomUUID()));
        long installationId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(activeInstallations.findActiveInstallationSnapshot(installationId))
                .isPresent();

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());

        assertThat(activeInstallations.findActiveInstallationSnapshot(installationId))
                .isEmpty();
    }
}
