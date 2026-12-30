package de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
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
