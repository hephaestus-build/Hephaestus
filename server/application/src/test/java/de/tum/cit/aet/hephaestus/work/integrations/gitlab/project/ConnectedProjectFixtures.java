package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;

public final class ConnectedProjectFixtures {
    private ConnectedProjectFixtures() {}

    /** The project as the workspace takes it from its GitLab connection. The caller stores it. */
    public static ConnectedProject connected(long workspaceId, Project project) {
        var connected = new ConnectedProject();
        connected.setWorkspaceId(workspaceId);
        connected.setConnectionId(WorkspaceTestFixtures.sourceId(workspaceId));
        connected.setProviderId(project.getProviderId());
        connected.setPathWithNamespace(project.getPathWithNamespace());
        connected.setNativeId(project.getNativeId());
        return connected;
    }
}
