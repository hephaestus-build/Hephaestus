package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RepositoryMonitorNameCollisionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Test
    void shouldRenameOtherMonitorsWhenAGitHubNameIsAlreadyHeld() {
        var workspace =
                createWorkspace("rename-collision", "Rename collision", "old", AccountType.ORG, persistUser("owner"));
        workspace.resume();
        workspaces.saveAndFlush(workspace);
        long installation = workspace.getId() + 10000;
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installation, null));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(31L, AccountType.ORG, "old", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var ended =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installation + 1, null));
        connections.saveAndFlush(ended);
        var retained = monitor(workspace, ended.getId(), "old/other", 3);
        var original = monitor(workspace, connection.getId(), "old/shared", 1);
        var target = monitor(workspace, connection.getId(), "new/shared", 2);
        var other = monitor(workspace, connection.getId(), "old/other", 3);
        var checkpoint = Instant.parse("2025-01-03T10:11:12Z");
        original.setRepositorySyncedAt(checkpoint);
        monitors.saveAndFlush(original);

        installationLifecycle.handleAccountRename(
                workspace.getId(), connection.getId(), installation, 31L, "old", "new", Instant.EPOCH);

        assertThat(monitors.findById(retained.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("old/other");
        var preserved = monitors.findById(original.getId()).orElseThrow();
        assertThat(preserved.getNameWithOwner()).isEqualTo("old/shared");
        assertThat(preserved.getNativeId()).isEqualTo(1);
        assertThat(preserved.getRepositorySyncedAt()).isEqualTo(checkpoint);
        assertThat(monitors.findById(target.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("new/shared");
        assertThat(monitors.findById(other.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("new/other");
    }

    private ConnectedRepository monitor(Workspace workspace, long connectionId, String name, long nativeId) {
        var monitor = new ConnectedRepository();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(connectionId);
        monitor.setServerId(WorkspaceTestFixtures.providerOf(monitor.getWorkspaceId(), connectionId));
        monitor.setNativeId(nativeId);
        monitor.setNameWithOwner(name);
        return monitors.saveAndFlush(monitor);
    }
}
