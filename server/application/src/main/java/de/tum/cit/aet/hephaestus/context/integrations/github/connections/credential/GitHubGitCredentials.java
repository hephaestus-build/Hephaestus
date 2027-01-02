package de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredentialSource;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.client.GitTokenCredential;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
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

    private final StoredCredentials credentials;
    private final GitHubAppTokenService appTokens;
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
    public GitAccess find(long workspaceId, long connectionId, String cloneUrl) {
        return find(workspaceId, connectionId, cloneUrl, false);
    }

    @Override
    public GitAccess findForSync(long workspaceId, long connectionId, String cloneUrl) {
        return find(workspaceId, connectionId, cloneUrl, true);
    }

    private GitAccess find(long workspaceId, long connectionId, String cloneUrl, boolean sync) {
        return credentials
                .find(workspaceId, connectionId, kind(), ConnectionPurpose.WORK)
                .flatMap(stored -> stored.connection()
                        .config()
                        .sourceAccess()
                        .filter(source -> source.allowsClone(cloneUrl))
                        .map(source -> access(
                                workspaceId,
                                stored.connection().fencingToken(),
                                cloneUrl,
                                source,
                                stored.bearer(),
                                sync)))
                .orElseGet(GitAccess.None::new);
    }

    private GitAccess access(
            long workspaceId,
            ConnectionFencingToken grant,
            String cloneUrl,
            SourceAccess source,
            @Nullable BearerToken bearer,
            boolean sync) {
        if (source.mode() == AuthMode.ACCESS_TOKEN) {
            return bearer == null || bearer.token().isBlank()
                    ? new GitAccess.None()
                    : new GitAccess.Granted(signIn(workspaceId, grant, cloneUrl, bearer.token(), sync));
        }
        if (!appTokens.isAppConfigured()) return new GitAccess.Granted(NOTHING);
        Long installationId = source.installationId();
        if (installationId == null) return new GitAccess.None();
        try {
            return new GitAccess.Granted(
                    signIn(workspaceId, grant, cloneUrl, appTokens.installationToken(installationId), sync));
        } catch (InstallationNotFoundException | InstallationRefusedException e) {
            if (sync) throw e;
            log.warn(
                    "GitHub ended the access of the installation: scopeId={}, installationId={}, error={}",
                    workspaceId,
                    installationId,
                    e.getClass().getSimpleName());
            return new GitAccess.None();
        } catch (RuntimeException e) {
            if (TransientFailures.isTransient(e)) return new GitAccess.Unavailable(e);
            log.warn(
                    "GitHub gave the App no installation token, and no outage explains it: scopeId={},"
                            + " installationId={}",
                    workspaceId,
                    installationId,
                    e);
            return new GitAccess.None();
        }
    }

    private GitCredential signIn(
            long workspaceId, ConnectionFencingToken grant, String cloneUrl, String token, boolean sync) {
        return new GitTokenCredential(
                token,
                cloneUrl,
                path -> github.ofWorkspace(workspaceId, grant)
                        .read(API_READ, Void.class, "/repos/{owner}/{name}", (Object[]) path.split("/")),
                () -> find(workspaceId, grant.connectionId(), cloneUrl, sync),
                failure -> {
                    if (!sync) return;
                    var missing = ProviderReply.causeOf(failure, InstallationNotFoundException.class);
                    if (missing != null) throw missing;
                    var refused = ProviderReply.causeOf(failure, InstallationRefusedException.class);
                    if (refused != null) throw refused;
                });
    }
}
