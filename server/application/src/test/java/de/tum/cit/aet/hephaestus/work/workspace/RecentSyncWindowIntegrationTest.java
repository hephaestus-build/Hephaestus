package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A recent sync window survives between runs on its sync target, apart from the backfill's cursor. */
class RecentSyncWindowIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Test
    void shouldReadAnOpenWindowBackOnTheSyncTargetUntilItCloses() {
        long monitorId = monitoredRepository();
        var opened = new RecentWindow("cursor-at-cap", Instant.parse("2026-11-20T03:00:00Z"));

        syncTargets.updateRecentWindow(monitorId, SyncCursorKind.PULL_REQUEST, opened);

        var target = syncTargets.findSyncTargetById(monitorId).orElseThrow();
        assertThat(target.pullRequestRecentWindow()).isEqualTo(opened);
        assertThat(target.issueRecentWindow()).isNull();
        assertThat(target.pullRequestSyncCursor()).as("the backfill's cursor").isNull();

        syncTargets.updateRecentWindow(monitorId, SyncCursorKind.PULL_REQUEST, null);

        assertThat(syncTargets.findSyncTargetById(monitorId).orElseThrow().pullRequestRecentWindow())
                .isNull();
    }

    private long monitoredRepository() {
        String suffix = Long.toString(System.nanoTime());
        var owner = persistUser("recent-window-owner-" + suffix);
        Workspace workspace = createWorkspace(
                "recent-window-" + suffix, "Recent window", "recent-window-org-" + suffix, AccountType.ORG, owner);
        long installationId = System.nanoTime();
        var github =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        github.setCredentials(new AppInstallationCredential(installationId, "app"), credentials);
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        connections.save(github);
        var monitor = new ConnectedRepository();
        monitor.setNativeId(1L);
        monitor.setNameWithOwner(workspace.getAccountLogin() + "/recent-window");
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setProviderId(WorkspaceTestFixtures.providerOf(workspace.getId(), monitor.getConnectionId()));
        return Objects.requireNonNull(monitors.save(monitor).getId());
    }
}
