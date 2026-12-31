package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;

/** Repositories that a workspace takes from GitHub, not stored yet. */
public final class ConnectedRepositoryFixtures {
    private ConnectedRepositoryFixtures() {}

    public static ConnectedRepository connectedRepository(Workspace workspace, String nameWithOwner, long nativeId) {
        return connected(WorkspaceTestFixtures.repositoryMonitor(workspace, nameWithOwner, nativeId));
    }

    public static ConnectedRepository connectedRepository(
            Workspace workspace, long connectionId, String nameWithOwner, long nativeId) {
        return connected(WorkspaceTestFixtures.repositoryMonitor(workspace, connectionId, nameWithOwner, nativeId));
    }

    /** The shared fixture finds the connection and its provider. */
    private static ConnectedRepository connected(RepositoryToMonitor binding) {
        var connected = new ConnectedRepository();
        connected.setWorkspaceId(binding.getWorkspaceId());
        connected.setConnectionId(binding.getConnectionId());
        connected.setProviderId(binding.getProviderId());
        connected.setNameWithOwner(binding.getNameWithOwner());
        connected.setNativeId(binding.getNativeId());
        return connected;
    }
}
