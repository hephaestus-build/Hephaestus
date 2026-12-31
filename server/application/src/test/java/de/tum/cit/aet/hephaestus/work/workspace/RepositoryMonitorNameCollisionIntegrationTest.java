package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectFixtures.connected;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RepositoryMonitorNameCollisionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private GitLabRepositoryMonitors gitlab;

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

        installationLifecycle.handleAccountRename(installation, 31L, "old", "new", Instant.EPOCH);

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

    @Test
    void shouldAddOtherMonitorsWhenAGitLabNameIsAlreadyHeld() {
        var workspace = createWorkspace(
                "gitlab-name-collision", "Name collision", "group", AccountType.ORG, persistUser("owner"));
        workspaces.saveAndFlush(workspace);
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(42L, AccountType.ORG, "group", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var stale =
                connectedProjects.saveAndFlush(connected(workspace.getId(), connection.getId(), "group/shared", 100));
        var replacement = project("group/shared", 101);
        var other = project("group/other", 102);

        assertThat(gitlab.monitorAll(workspace, connection.getId(), List.of(replacement, other)))
                .isEqualTo(1);

        assertThat(connectedProjects.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedProject::getNativeId)
                .containsExactlyInAnyOrder(100L, 102L);
        assertThat(connectedProjects.findById(stale.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo("group/shared");
    }

    private ConnectedRepository monitor(Workspace workspace, long connectionId, String name, long nativeId) {
        var monitor = new ConnectedRepository();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(connectionId);
        monitor.setProviderId(WorkspaceTestFixtures.providerOf(monitor.getWorkspaceId(), connectionId));
        monitor.setNativeId(nativeId);
        monitor.setNameWithOwner(name);
        return monitors.saveAndFlush(monitor);
    }

    private Project project(String path, long nativeId) {
        var project = new Project();
        project.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        project.setNativeId(nativeId);
        project.setName(path.substring(path.indexOf('/') + 1));
        project.setPathWithNamespace(path);
        project.setWebUrl("https://gitlab.com/" + path);
        project.setVisibility(ProjectVisibility.PRIVATE);
        return projects.saveAndFlush(project);
    }
}
