package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenUnavailableException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The Git access of a workspace: the server of its active GitHub connection and a token, from one read of it. */
@Component
@RequiredArgsConstructor
public class GitHubGitAccess {

    private static final Logger log = LoggerFactory.getLogger(GitHubGitAccess.class);

    private final SourceCredentials credentials;
    private final GitHubInstallationTokens appTokens;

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
     * Empty when the workspace has no active GitHub connection, or the connection has no token to give, for example
     * because GitHub refuses the App. Can call GitHub for an installation token, so call it with no transaction.
     *
     * @throws ScmTokenUnavailableException if GitHub does not answer or limits the App now
     */
    public Optional<Access> of(long workspaceId) {
        return credentials
                .withToken(workspaceId)
                .filter(read -> read.source().kind() == IntegrationKind.GITHUB)
                .flatMap(read -> access(workspaceId, read));
    }

    private Optional<Access> access(long workspaceId, SourceAccess read) {
        var connection = read.source();
        String stored = connection.serverUrl();
        String serverUrl = stored.isBlank() ? PersonSourceNamespace.GITHUB_DEFAULT_URL : stored;
        if (connection.authMode() == AuthMode.ACCESS_TOKEN) {
            var bearer = read.bearer();
            return bearer == null || bearer.token().isBlank()
                    ? Optional.empty()
                    : Optional.of(new Access(serverUrl, bearer.token()));
        }
        if (!appTokens.isAppConfigured()) return Optional.of(new Access(serverUrl, null));
        Long installationId = connection.installationId();
        if (installationId == null) return Optional.empty();
        try {
            return Optional.of(new Access(serverUrl, appTokens.installationToken(installationId)));
        } catch (InstallationNotFoundException | InstallationSuspendedException e) {
            log.warn(
                    "GitHub ended the access of the installation: scopeId={}, installationId={}, error={}",
                    workspaceId,
                    installationId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            if (TransientFailures.isTransient(e)) throw new ScmTokenUnavailableException(e);
            log.warn(
                    "GitHub gave the App no installation token, and no outage explains it: scopeId={}, installationId={}",
                    workspaceId,
                    installationId,
                    e);
            return Optional.empty();
        }
    }
}
