package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.integrations.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubApp;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The daily comparison closes a workspace through the same path as the uninstall event. GitHub is a fixture. */
class GitHubMissedUninstallsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private InstallationConnector connector;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private StoredConnectionQuery connections;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @UnboundEntryPoint
    @Test
    void shouldCloseOnlyTheWorkspacesWhoseUninstallEventNeverArrived() {
        // An app of its own, so the comparison does not reach the workspaces of other tests.
        long appId = newId();
        long uninstalled = newId();
        long installed = newId();
        Workspace lost = connectedWorkspace(appId, uninstalled);
        Workspace kept = connectedWorkspace(appId, installed);
        long suspended = newId();
        Workspace paused = connectedWorkspace(appId, suspended);
        binding.reportSuspension(suspended, true);
        long unknownApp = newId();
        Workspace unknown = connectedWorkspace(appId, unknownApp);
        jdbc.update("UPDATE connection SET github_app_id = NULL WHERE workspace_id = ?", unknown.getId());
        // GitHub lists one installation, and answers “not found” for the others.
        var app = mock(GitHubApp.class);
        when(app.isAppConfigured()).thenReturn(true);
        when(app.appId()).thenReturn(appId);
        var github = mock(AppInstallations.class);
        when(github.ids()).thenReturn(List.of(installed));
        var uninstalls = new GitHubMissedUninstalls(app, github, connections, binding, new SimpleMeterRegistry());

        // One run closes one of so few.
        uninstalls.closeMissed();
        uninstalls.closeMissed();

        assertThat(closed(lost)).isTrue();
        assertThat(closed(paused))
                .as("a suspended installation is compared too")
                .isTrue();
        assertThat(closed(kept)).isFalse();
        assertThat(closed(unknown)).as("its app is not known").isFalse();

        // The server start records the app of an installation that GitHub lists.
        connector.recordApp(unknown.getId(), unknownApp, appId);
        uninstalls.closeMissed();
        assertThat(closed(unknown)).isTrue();
    }

    private Workspace connectedWorkspace(long appId, long installationId) {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("missed-" + newId()));
        connect.withInstallation(
                workspace.getId(),
                new GitHubAppConfig(installationId, appId, null),
                "missed-" + installationId,
                "install-bind-" + installationId);
        return workspace;
    }

    private boolean closed(Workspace workspace) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT w.status = 'SUSPENDED' AND w.closing_at IS NOT NULL AND c.state = 'DISCONNECTED'
                FROM workspace w JOIN connection c ON c.workspace_id = w.id
                WHERE w.id = ?
                """, Boolean.class, workspace.getId()));
    }

    private static long newId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
