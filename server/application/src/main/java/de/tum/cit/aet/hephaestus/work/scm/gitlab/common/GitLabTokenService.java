package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Reads the current GitLab token and the server address for workspace requests. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTokenService {

    private final SourceConnections sources;
    private final SourceCredentials credentials;
    private final GitLabProperties properties;

    public GitLabTokenService(SourceConnections sources, SourceCredentials credentials, GitLabProperties properties) {
        this.sources = sources;
        this.credentials = credentials;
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
        SourceAccess access = credentials
                .withToken(scopeId)
                .filter(read -> read.source().kind() == IntegrationKind.GITLAB)
                .orElseThrow(() -> new IllegalStateException(
                        "Scope " + scopeId + " is not active or has no active GitLab connection."));

        String token = access.bearer() == null ? null : access.bearer().token();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(
                    "Scope " + scopeId + " is configured for GitLab PAT access but no token is stored.");
        }
        return token;
    }

    /**
     * Resolves the GitLab server URL for a scope.
     * <p>
     * Returns the server URL of the workspace's connection. A workspace with no GitLab connection gets
     * the configured default.
     *
     * @param scopeId the workspace/scope ID
     * @return the server URL (never null, never blank)
     */
    public String resolveServerUrl(Long scopeId) {
        return sources.findActive(scopeId, IntegrationKind.GITLAB)
                .map(source -> serverUrlOf(source.serverUrl()))
                .orElseGet(properties::defaultServerUrl);
    }

    /** The server URL that a connection stores, as the API clients address it. */
    public String serverUrlOf(String configured) {
        return GitLabWebClients.serverUrlOf(configured);
    }
}
