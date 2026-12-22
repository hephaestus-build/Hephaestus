package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenSource;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * {@link ScmTokenSource} for GitHub — exposes either a minted GitHub App installation
 * token or a stored PAT for the workspace's active GitHub connection.
 *
 * <p>{@link GitHubWorkspaceAccess} reads the token. The returned server URL is whatever the
 * active connection's config carries, defaulting to {@code https://github.com} when blank.
 */
@Component
public class GitHubScmTokenSource implements ScmTokenSource {

    private static final String DEFAULT_GITHUB_URL = "https://github.com";

    private final ConnectionService connectionService;
    private final GitHubWorkspaceAccess workspaceAccess;

    public GitHubScmTokenSource(ConnectionService connectionService, GitHubWorkspaceAccess workspaceAccess) {
        this.connectionService = connectionService;
        this.workspaceAccess = workspaceAccess;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<String> accessToken(long scopeId, String cloneUrl) {
        return workspaceAccess
                .of(scopeId)
                .filter(access -> access.reaches(cloneUrl))
                .flatMap(access -> Optional.ofNullable(access.token()));
    }

    @Override
    public Optional<String> serverUrl(long scopeId) {
        return connectionService
                .findActive(scopeId, IntegrationKind.GITHUB)
                .map(c -> {
                    if (c.getConfig() instanceof ConnectionConfig.GitHubAppConfig app) {
                        return app.serverUrl();
                    }
                    if (c.getConfig() instanceof ConnectionConfig.GitHubPatConfig pat) {
                        return pat.serverUrl();
                    }
                    return null;
                })
                .filter(u -> u != null && !u.isBlank())
                .or(() -> Optional.of(DEFAULT_GITHUB_URL));
    }

    @Override
    public Optional<String> reviewHeadRef(long pullRequestNumber) {
        return pullRequestNumber > 0 ? Optional.of("refs/pull/" + pullRequestNumber + "/head") : Optional.empty();
    }
}
