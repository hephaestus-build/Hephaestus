package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Reads the server address and the token of a workspace's GitLab connection for its requests. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTokenService {

    private final SourceCredentials credentials;

    public GitLabTokenService(SourceCredentials credentials) {
        this.credentials = credentials;
    }

    /**
     * The server and the Personal Access Token of a scope's GitLab connection, from one read of it, so the token goes
     * only to the server it was stored with.
     *
     * @throws IllegalStateException if the scope is suspended or purged, or has no active GitLab connection or no token
     */
    public ServerAccess access(long scopeId) {
        var active = credentials
                .withToken(scopeId)
                .filter(read -> read.source().kind() == IntegrationKind.GITLAB)
                .orElseThrow(() -> new IllegalStateException("Scope " + scopeId + " has no active GitLab connection."));
        var bearer = active.bearer();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException("The GitLab connection of scope " + scopeId + " has no stored token.");
        }
        return new ServerAccess(serverUrlOf(active.source().serverUrl()), bearer.token());
    }

    /** The server URL that a connection stores, as the API clients address it. */
    public String serverUrlOf(String configured) {
        return GitLabWebClients.serverUrlOf(configured);
    }

    /** A server URL as the API clients address it, and the token that belongs to it. */
    public record ServerAccess(String serverUrl, String token) {
        /** Excludes the token value to prevent accidental credential exposure in logs. */
        @Override
        public String toString() {
            return "ServerAccess[serverUrl=" + serverUrl + "]";
        }
    }
}
