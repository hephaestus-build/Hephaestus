package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** The workspace and repository filter of prepared GitLab work. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabRouteHold {
    private final WorkspaceLookup workspaces;
    private final WorkspaceScopeFilter workspaceScopeFilter;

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
