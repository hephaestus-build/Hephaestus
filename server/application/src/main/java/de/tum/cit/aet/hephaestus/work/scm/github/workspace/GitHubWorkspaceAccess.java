package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.AuthMode;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The Git access of a workspace: the server of its active GitHub connection and a token, from one read of it. */
@Component
@RequiredArgsConstructor
public class GitHubWorkspaceAccess {

    private static final Logger log = LoggerFactory.getLogger(GitHubWorkspaceAccess.class);

    private final ActiveScmCredentials credentials;
    private final GitHubAppTokenService appTokens;

    /**
     * @param token null only for a connection to the GitHub App on a server that has no App configured, which can read
     *              public repositories
     */
    public record Access(String serverUrl, @Nullable String token) {
        /** Whether {@code url} is on the server of this access. */
        public boolean reaches(String url) {
            var origin = ScmOrigin.of(url);
            return origin.isPresent() && origin.equals(ScmOrigin.of(serverUrl));
        }

        /** Keeps the token out of logs and test failure output. */
        @Override
        public String toString() {
            return "Access[serverUrl=" + serverUrl + ", token=" + (token == null ? "null" : "***") + "]";
        }
    }

    /**
     * Empty when the workspace has no active GitHub connection, or the connection has no token to give. Can call GitHub
     * for an installation token, so call it with no transaction.
     */
    public Optional<Access> of(long workspaceId) {
        return credentials
                .withToken(workspaceId)
                .filter(source -> source.kind() == IntegrationKind.GITHUB)
                .flatMap(source -> access(workspaceId, source));
    }

    private Optional<Access> access(long workspaceId, ActiveScm source) {
        var connection = source.connection();
        String stored = connection.serverUrl();
        String serverUrl = stored == null || stored.isBlank() ? PersonSourceNamespace.GITHUB_DEFAULT_URL : stored;
        if (connection.authMode() == AuthMode.PERSONAL_ACCESS_TOKEN) {
            var bearer = source.bearer();
            return bearer == null || bearer.token().isBlank()
                    ? Optional.empty()
                    : Optional.of(new Access(serverUrl, bearer.token()));
        }
        if (!appTokens.isConfigured()) return Optional.of(new Access(serverUrl, null));
        Long installationId = connection.installationId();
        if (installationId == null) return Optional.empty();
        try {
            return Optional.of(new Access(serverUrl, appTokens.getInstallationToken(installationId)));
        } catch (RuntimeException e) {
            log.warn(
                    "Failed to mint GitHub App installation token: scopeId={}, installationId={}, error={}",
                    workspaceId,
                    installationId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
