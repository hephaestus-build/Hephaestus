package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Reads the current GitLab token and the server address for workspace requests. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTokenService {

    private final InstallationTokenProvider tokenProvider;
    private final GitLabProperties properties;

    public GitLabTokenService(InstallationTokenProvider tokenProvider, GitLabProperties properties) {
        this.tokenProvider = tokenProvider;
        this.properties = properties;
    }

    /**
     * Gets the Personal Access Token for a scope.
     *
     * @param scopeId the workspace/scope ID
     * @return the PAT
     * @throws IllegalStateException if scope is not active or has no token
     */
    public String getAccessToken(Long scopeId) {
        var access = tokenProvider.access(scopeId, IntegrationKind.GITLAB);
        if (!access.active()) {
            throw new IllegalStateException(
                    "Scope " + scopeId + " is not active (suspended or purged). Refusing to provide token.");
        }

        String token = access.personalAccessToken();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(
                    "Scope " + scopeId + " is configured for GitLab PAT access but no token is stored.");
        }
        return token;
    }

    /**
     * Resolves the GitLab server URL for a scope.
     * <p>
     * Returns the server URL of the workspace's connection. A workspace with no connection gets
     * the configured default.
     *
     * @param scopeId the workspace/scope ID
     * @return the server URL (never null, never blank)
     */
    public String resolveServerUrl(Long scopeId) {
        String configured =
                tokenProvider.connection(scopeId, IntegrationKind.GITLAB).serverUrl();
        return configured == null ? properties.defaultServerUrl() : serverUrlOf(configured);
    }

    /** The server URL that a connection stores, as the API clients address it. */
    public String serverUrlOf(String configured) {
        return GitLabWebClients.serverUrlOf(configured);
    }
}
