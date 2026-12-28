package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Holds the connection a route names for the rest of the caller's transaction, and says why it is no longer the
 * connection of the group that the route names. A disconnect waits for that transaction, or it is seen here.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabRouteHold {
    private final ConnectionLocks locks;
    private final ActiveConnections sources;
    private final WorkspaceLookup workspaces;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final GitLabCalls gitLabInstance;

    /**
     * Why the held connection is not the active GitLab connection of group {@code groupId}. A hook names no path, because
     * the group can get another one.
     *
     * @throws ConnectionEndedException when the workspace is suspended, so that the inbox keeps the event until the
     *     workspace is active again
     */
    @Nullable
    String mismatch(long workspaceId, long connectionId, long groupId) {
        ActiveConnection source = locks.holdActive(workspaceId, IntegrationKind.GITLAB)
                .filter(held -> held.fencingToken().connectionId() == connectionId)
                .flatMap(held -> sources.findActive(workspaceId, IntegrationKind.GITLAB))
                .orElse(null);
        if (source == null) {
            return "connectionInactive";
        }
        var status = workspace(workspaceId).getStatus();
        if (status == Workspace.WorkspaceStatus.SUSPENDED) {
            throw new ConnectionEndedException(workspaceId);
        }
        if (status != Workspace.WorkspaceStatus.ACTIVE
                || !workspaceScopeFilter.isWorkspaceAllowed(accountLogin(workspaceId))) {
            return "workspaceInactive";
        }
        if (!source.isAt(gitLabInstance.defaultServerUrl())) {
            return "instanceMismatch";
        }
        if (GroupFacts.groupOf(source).filter(connected -> connected == groupId).isEmpty()) {
            return "groupMismatch";
        }
        return null;
    }

    /** Whether {@code groupPath} is the present path of the workspace's group. */
    boolean isGroupAt(long workspaceId, String groupPath) {
        return groupPath.equals(accountLogin(workspaceId));
    }

    boolean allows(long workspaceId, String repositoryPath) {
        return workspaceScopeFilter.isGroupRepositoryAllowed(accountLogin(workspaceId), repositoryPath);
    }

    private @Nullable String accountLogin(long workspaceId) {
        return workspace(workspaceId).getAccountLogin();
    }

    Workspace workspace(long workspaceId) {
        return workspaces.find(workspaceId).orElseThrow();
    }
}
