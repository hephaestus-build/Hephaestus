package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository;

import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryOriginNotSupportedException;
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
    private final SourceCredentials connections;
    private final GitLabTokenService tokens;
    private final GitLabCalls gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * Empty without an active GitLab connection that stores a token. The access is taken before the server is checked, so
     * a connection that another one replaces in between asks nothing.
     *
     * @throws RepositoryOriginNotSupportedException before GitLab is asked, when the server is not the one that this
     *     connection's repositories are recorded under
     */
    @Override
    public Optional<RepositoryIdentity> resolve(long workspaceId, String fullPath) {
        GitLabCalls.Access access;
        try {
            access = gitlab.ofWorkspace(workspaceId);
        } catch (IllegalStateException notConnected) {
            return Optional.empty();
        }
        if (connections
                .findActiveBearerConnection(workspaceId, IntegrationKind.GITLAB, tokens::serverUrlOf)
                .isEmpty()) return Optional.empty();
        return projects.fetchProject(access, fullPath).flatMap(project -> {
            String reportedPath = project.fullPath();
            if (reportedPath == null) return Optional.empty();
            return Optional.of(new RepositoryIdentity(extractNumericId(project.id()), reportedPath));
        });
    }
}
