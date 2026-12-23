package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Signs Git in at GitHub with the stored personal token or with a token of the installation. */
@Component
@RequiredArgsConstructor
class GitHubGitCredentials implements GitCredentialSource {

    private static final Logger log = LoggerFactory.getLogger(GitHubGitCredentials.class);

    private final SourceCredentials credentials;
    private final GitHubInstallationTokens appTokens;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String reviewHead(long number) {
        return "refs/pull/" + number + "/head";
    }

    @Override
    public GitAccess find(long workspaceId, String cloneUrl) {
        return credentials
                .withToken(workspaceId)
                .filter(read -> read.source().kind() == kind() && read.source().isAt(cloneUrl))
                .map(read -> access(workspaceId, read))
                .orElseGet(GitAccess.None::new);
    }

    private GitAccess access(long workspaceId, SourceAccess read) {
        var connection = read.source();
        if (connection.authMode() == AuthMode.ACCESS_TOKEN) {
            var bearer = read.bearer();
            return bearer == null || bearer.token().isBlank()
                    ? new GitAccess.None()
                    : new GitAccess.Granted(signIn(bearer.token()));
        }
        if (!appTokens.isAppConfigured()) return new GitAccess.Granted(() -> null);
        Long installationId = connection.installationId();
        if (installationId == null) return new GitAccess.None();
        try {
            return new GitAccess.Granted(signIn(appTokens.installationToken(installationId)));
        } catch (InstallationNotFoundException | InstallationSuspendedException e) {
            log.warn(
                    "GitHub ended the access of the installation: scopeId={}, installationId={}, error={}",
                    workspaceId,
                    installationId,
                    e.getClass().getSimpleName());
            return new GitAccess.None();
        } catch (RuntimeException e) {
            if (TransientFailures.isTransient(e)) return new GitAccess.Unavailable(e);
            log.warn(
                    "GitHub gave the App no installation token, and no outage explains it: scopeId={}, installationId={}",
                    workspaceId,
                    installationId,
                    e);
            return new GitAccess.None();
        }
    }

    private static GitCredential signIn(String token) {
        var signIn = new UsernamePasswordCredentialsProvider("oauth2", token);
        return () -> signIn;
    }
}
