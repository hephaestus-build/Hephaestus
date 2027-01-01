package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;

/** Repositories that a workspace takes from GitHub, not stored yet. */
public final class ConnectedRepositoryFixtures {
    private ConnectedRepositoryFixtures() {}

    public static ConnectedRepository connectedRepository(Workspace workspace, String nameWithOwner, long nativeId) {
        return connectedRepository(workspace, WorkspaceTestFixtures.connectionOf(workspace), nameWithOwner, nativeId);
    }

    public static ConnectedRepository connectedRepository(
            Workspace workspace, long connectionId, String nameWithOwner, long nativeId) {
        return connectedRepository(Objects.requireNonNull(workspace.getId()), connectionId, nameWithOwner, nativeId);
    }

    public static ConnectedRepository connectedRepository(
            long workspaceId, long connectionId, String nameWithOwner, long nativeId) {
        var connected = new ConnectedRepository();
        connected.setWorkspaceId(workspaceId);
        connected.setConnectionId(connectionId);
        connected.setServerId(WorkspaceTestFixtures.providerOf(workspaceId, connectionId));
        connected.setNameWithOwner(nameWithOwner);
        connected.setNativeId(nativeId);
        return connected;
    }
}
