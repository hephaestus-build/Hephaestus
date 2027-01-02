package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabRepositoryIdentityLookup implements RepositoryIdentityLookup {
    private final GitLabProjectSyncService projects;
    private final GitLabCalls gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /** Empty without an active GitLab connection that stores a token. */
    @Override
    public Optional<RepositoryIdentity> resolve(long workspaceId, ConnectionFencingToken grant, String fullPath) {
        GitLabCalls.Access access;
        try {
            access = gitlab.ofWorkspace(workspaceId, grant);
        } catch (ConnectionEndedException | IllegalStateException notConnected) {
            return Optional.empty();
        }
        return projects.fetchProject(access, fullPath).flatMap(project -> {
            String reportedPath = project.fullPath();
            if (reportedPath == null) return Optional.empty();
            return Optional.of(new RepositoryIdentity(extractNumericId(project.id()), reportedPath));
        });
    }
}
