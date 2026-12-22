package de.tum.cit.aet.hephaestus.connections.scm.github;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class GitHubConnectionRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private GitHubConnectionRepository installations;

    @Autowired
    private InstallationConnections activeInstallations;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private Environment environment;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadOnlyTheActiveInstallationFenceWithAnIndexedGenericPlan() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("installation-" + UUID.randomUUID()));
        long installationId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                Long.toString(installationId),
                new GitHubAppConfig(installationId, "org", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);

        var captured = installations
                .findActiveInstallationSnapshot(Long.toString(installationId))
                .orElseThrow();

        assertThat(captured.connectionId()).isEqualTo(connection.getId());
        assertThat(captured.workspaceId()).isEqualTo(workspace.getId());
        assertThat(captured.lifecycleGeneration()).isEqualTo(connection.getLifecycleGeneration());
        assertThat(captured.version()).isEqualTo(connection.getVersion());
        assertThat(new QueryPlans(environment)
                        .fullScans(List.of(GitHubConnectionRepository.ACTIVE_INSTALLATION_SNAPSHOT_SQL.replace(
                                ":instanceKey", "?"))))
                .isEmpty();
    }

    @Test
    void shouldFindNoInstallationWhileItsWorkspaceIsSuspended() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("installation-" + UUID.randomUUID()));
        long installationId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                Long.toString(installationId),
                new GitHubAppConfig(installationId, "org", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(activeInstallations.findActiveInstallationSnapshot(installationId))
                .isPresent();

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());

        assertThat(activeInstallations.findActiveInstallationSnapshot(installationId))
                .isEmpty();
    }
}
