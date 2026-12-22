package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ProvisioningListener;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The daily comparison closes a workspace through the same path as the uninstall event. GitHub is a fixture. */
class GitHubMissedUninstallsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ConnectionQueries queries;

    @Autowired
    private ProvisioningListener provisioning;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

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
        jdbc.update("UPDATE connection SET state = 'SUSPENDED' WHERE workspace_id = ?", paused.getId());
        long unknownApp = newId();
        Workspace unknown = connectedWorkspace(appId, unknownApp);
        jdbc.update("UPDATE connection SET config = config - 'appId' WHERE workspace_id = ?", unknown.getId());
        var tokens = mock(GitHubAppTokenService.class);
        when(tokens.isConfigured()).thenReturn(true);
        when(tokens.getConfiguredAppId()).thenReturn(appId);
        when(tokens.installations())
                .thenReturn(List.of(new AppInstallation(installed, "Organization", null, null, null)));
        when(tokens.installation(uninstalled)).thenThrow(new InstallationNotFoundException(uninstalled));

        when(tokens.installation(suspended)).thenThrow(new InstallationNotFoundException(suspended));
        when(tokens.installation(unknownApp)).thenThrow(new InstallationNotFoundException(unknownApp));
        var uninstalls = new GitHubMissedUninstalls(tokens, queries, provisioning, new SimpleMeterRegistry());

        // One run closes one of so few.
        uninstalls.closeMissed();
        uninstalls.closeMissed();

        assertThat(closed(lost)).isTrue();
        assertThat(closed(paused)).as("a suspended connection is compared too").isTrue();
        assertThat(closed(kept)).isFalse();
        assertThat(closed(unknown)).as("its app is not known").isFalse();

        // The server start binds every installation that GitHub lists, which records the app.
        bind(unknown, appId, unknownApp);
        uninstalls.closeMissed();
        assertThat(closed(unknown)).isTrue();
    }

    private Workspace connectedWorkspace(long appId, long installationId) {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("missed-" + newId()));
        bind(workspace, appId, installationId);
        return workspace;
    }

    private void bind(Workspace workspace, long appId, long installationId) {
        transactions.executeWithoutResult(status -> connections.upsertGitHubAppConnection(
                workspaces.findById(workspace.getId()).orElseThrow(),
                appId,
                installationId,
                "missed-" + installationId,
                "install-bind-" + installationId));
    }

    private boolean closed(Workspace workspace) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT w.status = 'SUSPENDED' AND w.closing_at IS NOT NULL AND c.state = 'UNINSTALLED'
                FROM workspace w JOIN connection c ON c.workspace_id = w.id
                WHERE w.id = ?
                """, Boolean.class, workspace.getId()));
    }

    private static long newId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
