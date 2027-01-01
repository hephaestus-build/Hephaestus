package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Fetches the mirror of a GitLab project for the commits of a push or of a sync. */
@Component
@RequiredArgsConstructor
public class GitLabRepositoryFetch {
    private final ActiveConnections sources;
    private final GitCredentials credentials;
    private final GitRepositoryManager git;

    /**
     * @return the server that the project was fetched from
     * @throws IllegalStateException if the workspace has no active GitLab connection that Git can sign in with
     */
    public String fetch(RepositoryKey key, String projectPath, long connectionId) {
        long workspaceId = key.workspaceId();
        String serverUrl = sources.findForRequests(workspaceId, connectionId)
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .map(ActiveConnection::serverUrl)
                .orElseThrow(() -> noAccess(workspaceId));
        String cloneUrl = GitCloneUrl.require(serverUrl, projectPath);
        var credential = credentials
                .find(workspaceId, connectionId, IntegrationKind.GITLAB, cloneUrl)
                .orElseThrow(() -> noAccess(workspaceId));
        git.ensureRepository(key, cloneUrl, credential);
        return serverUrl;
    }

    private static IllegalStateException noAccess(long workspaceId) {
        return new IllegalStateException("Workspace " + workspaceId + " has no GitLab access for Git");
    }
}
