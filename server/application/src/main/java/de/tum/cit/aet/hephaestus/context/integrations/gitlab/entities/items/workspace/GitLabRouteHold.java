package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** The workspace and repository filter of prepared GitLab work. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabRouteHold {
    private final WorkspaceLookup workspaces;
    private final ActiveConnections sources;
    private final WorkspaceScopeFilter workspaceScopeFilter;

    boolean isGroupAt(long workspaceId, long connectionId, String path) {
        return sources.findActive(workspaceId, connectionId)
                .filter(source -> path.equals(source.accountPath()))
                .isPresent();
    }

    boolean allows(String repositoryPath) {
        return workspaceScopeFilter.isRepositoryAllowed(repositoryPath);
    }

    Workspace workspace(long workspaceId) {
        return workspaces.find(workspaceId).orElseThrow();
    }
}
