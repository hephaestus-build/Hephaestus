package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.RepositoryConnections;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops.Stop;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The projects that a workspace stopped on a GitLab server. A stop outlives the project's mirror and the connection to
 * the server. Each change joins the caller's transaction, which holds the row of the connection first, so that a stop,
 * an add, a discovery and a removal of kept work wait for each other.
 *
 * <p>Row security shows a stop only to its workspace. The request or the job binds that workspace before its transaction.
 * PostgreSQL refuses the statement of a caller without one, so that caller never reads "nothing is stopped".
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class StoppedProjectStore implements WorkspaceBoundPurge {
    private final StoppedProjectRepository projects;
    private final RepositoryConnections settings;
    private final IdentityProviderLookup providers;

    /** Empty when nothing is stopped on the server. The text of {@code serverUrl} must be the registered one. */
    @Transactional(readOnly = true)
    public List<Stop> stopped(long workspaceId, long connectionId, String serverUrl) {
        return projects.findStopped(workspaceId, provider(serverUrl), connectionId).stream()
                .map(row -> new Stop(row.nativeId(), row.receipt()))
                .toList();
    }

    /** Stops the project under a new receipt, which replaces an earlier one. */
    public void stop(long workspaceId, long connectionId, String serverUrl, long nativeId, @Nullable UUID receipt) {
        long serverId = provider(serverUrl);
        projects.stop(workspaceId, serverId, connectionId, nativeId, receipt);
        // Only a pause keeps a receipt. Ending the project still excludes it from group discovery.
        if (receipt == null) settings.remove(workspaceId, serverId, nativeId, connectionId);
        else settings.pause(workspaceId, serverId, nativeId, connectionId);
    }

    /** Ends the stop and its receipt. */
    public void include(long workspaceId, long connectionId, String serverUrl, long nativeId) {
        long serverId = provider(serverUrl);
        projects.include(workspaceId, serverId, connectionId, nativeId);
        projects.overrideUnassigned(workspaceId, serverId, connectionId, nativeId);
        settings.resume(workspaceId, serverId, nativeId, connectionId);
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its stops. */
    @Override
    public void deleteBoundRows(long workspaceId) {
        projects.deleteAllByWorkspaceId(workspaceId);
    }

    /** The activation of a connection registers its server under the same text. */
    private long provider(String serverUrl) {
        return providers
                .findId(IdentityProviderType.GITLAB, serverUrl)
                .orElseThrow(() -> new IllegalStateException("The server of the active connection is not registered"));
    }
}
