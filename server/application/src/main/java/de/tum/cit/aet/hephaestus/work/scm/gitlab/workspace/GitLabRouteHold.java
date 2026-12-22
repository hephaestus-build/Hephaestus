package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.connection.GitLabSource;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.Optional;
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
    private final ConnectionGrants grants;
    private final ConnectionSources sources;
    private final WorkspaceLookup workspaces;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final GitLabProperties gitLabProperties;

    /** Why the held connection is not the active GitLab connection of group {@code groupId} at {@code groupPath}. */
    @Nullable
    String mismatch(long workspaceId, long connectionId, long groupId, String groupPath) {
        GitLabSource source = grants.holdActive(workspaceId, IntegrationKind.GITLAB)
                .filter(held -> held.grant().connectionId() == connectionId)
                .flatMap(held -> sources.findActiveGitLab(workspaceId))
                .orElse(null);
        if (source == null) {
            return "connectionInactive";
        }
        Workspace workspace = workspace(workspaceId);
        if (workspace.getStatus() != Workspace.WorkspaceStatus.ACTIVE
                || !workspaceScopeFilter.isWorkspaceAllowed(workspace)) {
            return "workspaceInactive";
        }
        Optional<String> configured = ScmOrigin.of(gitLabProperties.defaultServerUrl());
        if (configured.isEmpty() || !ScmOrigin.of(source.serverUrl()).equals(configured)) {
            return "instanceMismatch";
        }
        String accountLogin = workspace.getAccountLogin();
        if (source.groupId() != groupId || accountLogin == null || !accountLogin.equalsIgnoreCase(groupPath)) {
            return "groupMismatch";
        }
        return null;
    }

    Workspace workspace(long workspaceId) {
        return workspaces.find(workspaceId).orElseThrow();
    }
}
