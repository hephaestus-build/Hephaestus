package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.connections.provider.calls.GitTokenCredential;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Signs Git in at GitHub with the stored personal token or with a token of the installation. */
@Component
@RequiredArgsConstructor
class GitHubGitCredentials implements GitCredentialSource {

    private static final Logger log = LoggerFactory.getLogger(GitHubGitCredentials.class);

    private static final Duration API_READ = Duration.ofSeconds(15);

    /** Without an App there is no credential that an API read could check. */
    private static final GitCredential NOTHING = new GitCredential() {
        @Override
        public @Nullable CredentialsProvider signIn() {
            return null;
        }

        @Override
        public GitRefusal afterRefusal() {
            return GitRefusal.Reason.REPOSITORY;
        }
    };

    private final SourceCredentials credentials;
    private final GitHubInstallationTokens appTokens;
    private final GitHubCalls github;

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
                .map(read -> access(workspaceId, cloneUrl, read))
                .orElseGet(GitAccess.None::new);
    }

    private GitAccess access(long workspaceId, String cloneUrl, SourceAccess read) {
        var connection = read.source();
        if (connection.authMode() == AuthMode.ACCESS_TOKEN) {
            var bearer = read.bearer();
            return bearer == null || bearer.token().isBlank()
                    ? new GitAccess.None()
                    : new GitAccess.Granted(signIn(workspaceId, cloneUrl, bearer.token()));
        }
        if (!appTokens.isAppConfigured()) return new GitAccess.Granted(NOTHING);
        Long installationId = connection.installationId();
        if (installationId == null) return new GitAccess.None();
        try {
            return new GitAccess.Granted(signIn(workspaceId, cloneUrl, appTokens.installationToken(installationId)));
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

    private GitCredential signIn(long workspaceId, String cloneUrl, String token) {
        return new GitTokenCredential(
                token,
                cloneUrl,
                path -> github.ofWorkspace(workspaceId)
                        .read(API_READ, Void.class, "/repos/{owner}/{name}", (Object[]) path.split("/")),
                this,
                workspaceId);
    }
}
