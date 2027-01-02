package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;

public final class ConnectedProjectFixtures {
    private ConnectedProjectFixtures() {}

    /** The project as the workspace takes it from its GitLab connection. The caller stores it. */
    public static ConnectedProject connected(long workspaceId, Project project) {
        var connected = new ConnectedProject();
        connected.setWorkspaceId(workspaceId);
        connected.setConnectionId(WorkspaceTestFixtures.sourceId(workspaceId));
        connected.setServerId(project.getServerId());
        connected.setPathWithNamespace(project.getPathWithNamespace());
        connected.setNativeId(project.getNativeId());
        return connected;
    }

    /** A project that no row of this server stores yet. */
    public static ConnectedProject connected(
            long workspaceId, long connectionId, String pathWithNamespace, long nativeId) {
        var connected = new ConnectedProject();
        connected.setWorkspaceId(workspaceId);
        connected.setConnectionId(connectionId);
        connected.setServerId(WorkspaceTestFixtures.providerOf(workspaceId, connectionId));
        connected.setPathWithNamespace(pathWithNamespace);
        connected.setNativeId(nativeId);
        return connected;
    }
}
