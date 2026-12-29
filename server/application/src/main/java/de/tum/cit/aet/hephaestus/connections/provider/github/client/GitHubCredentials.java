package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.SourceAccess;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Finds the credential of a GitHub call. A function gives the current one for each attempt, so ask it before each
 * request. It can read the database and mint a token, for which it takes the time that the call has left.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class GitHubCredentials {
    private final StoredCredentials connections;
    private final InstallationTokens tokens;
    private final ConnectionProblemRecorder problems;

    /** @throws IllegalStateException if the workspace has no active GitHub connection */
    Function<Duration, GitHubCredential> ofWorkspace(long workspaceId, ConnectionPurpose purpose) {
        var began = connections
                .find(workspaceId, IntegrationKind.GITHUB, purpose)
                .orElseThrow(() -> new IllegalStateException(
                        "Scope " + workspaceId + " is not active or has no active GitHub connection."))
                .connection()
                .fencingToken();
        return follow(workspaceId, began, purpose, workspaceId);
    }

    /** Every attempt must use the credential that also authorizes the write of the complete list. */
    Function<Duration, GitHubCredential> granted(Grant grant) {
        long workspaceId = grant.connection().workspaceId();
        var fence = ConnectionFencingToken.from(grant);
        if (fence.kind() != IntegrationKind.GITHUB) throw new IllegalArgumentException("Expected a GitHub source");
        return left -> {
            var stored = connections.require(workspaceId, fence, ConnectionPurpose.WORK);
            if (!accessOf(stored).isAt(PersonSourceNamespace.GITHUB_DEFAULT_URL)
                    || !Objects.equals(
                            stored.connection().config().providerAccountId(),
                            grant.connection().providerAccountId())) throw new ConnectionEndedException(workspaceId);
            return current(workspaceId, stored, left);
        };
    }

    /** Follows a renewed token of {@code began}. It ends as {@link StoredCredentials#follow} says. */
    Function<Duration, GitHubCredential> ofWorkspace(long workspaceId, ConnectionFencingToken began) {
        return follow(workspaceId, began, ConnectionPurpose.WORK, workspaceId);
    }

    /** As {@link #ofWorkspace(long, ConnectionFencingToken)}, but neither the read nor a refusal is recorded. */
    Function<Duration, GitHubCredential> afterRestore(long workspaceId, ConnectionFencingToken began) {
        return follow(workspaceId, began, ConnectionPurpose.RESTORE_READBACK, null);
    }

    /** @param recordedOn the workspace whose connection hears of a refusal, or null */
    private Function<Duration, GitHubCredential> follow(
            long workspaceId, ConnectionFencingToken began, ConnectionPurpose purpose, @Nullable Long recordedOn) {
        return left -> current(
                recordedOn,
                connections.follow(
                        workspaceId,
                        IntegrationKind.GITHUB,
                        began.connectionId(),
                        began.lifecycleGeneration(),
                        purpose),
                left);
    }

    Function<Duration, GitHubCredential> ofInstallation(long installationId) {
        return left -> current(installationId, left);
    }

    Function<Duration, GitHubCredential> ofToken(String token) {
        var credential = new GitHubCredential(token, GitHubLimits.user(token), null, null);
        return left -> credential;
    }

    /** The name under which GitHub counts the workspace's calls. It mints no token. */
    Optional<String> limitOf(long workspaceId) {
        return connections
                .find(workspaceId, IntegrationKind.GITHUB, ConnectionPurpose.WORK)
                .flatMap(stored -> {
                    Long installationId = accessOf(stored).installationId();
                    if (installationId != null) return Optional.of(GitHubLimits.installation(installationId));
                    return Optional.ofNullable(stored.token()).map(token -> GitHubLimits.user(token.token()));
                });
    }

    /** GitHub refused {@code credential} itself. It writes down what a person must repair, and never throws. */
    void refused(GitHubCredential credential) {
        if (credential.installationId() != null) {
            log.warn("GitHub refused the token of an installation: installationId={}", credential.installationId());
            tokens.dropToken(credential.installationId(), credential.token());
        } else if (credential.workspaceId() != null) {
            try {
                problems.observeCredential(IntegrationKind.GITHUB, credential.workspaceId(), credential.token(), true);
            } catch (RuntimeException failure) {
                // The caller must see GitHub's refusal, not that this server could not write it down.
                log.warn(
                        "Could not record GitHub credential refusal: workspaceId={}",
                        credential.workspaceId(),
                        failure);
            }
        }
    }

    private GitHubCredential current(long installationId, Duration left) {
        return new GitHubCredential(
                tokens.installationToken(installationId, left),
                GitHubLimits.installation(installationId),
                installationId,
                null);
    }

    private static SourceAccess accessOf(StoredCredential stored) {
        return stored.connection().config().sourceAccess().orElseThrow();
    }

    private GitHubCredential current(@Nullable Long recordedOn, StoredCredential stored, Duration left) {
        var access = accessOf(stored);
        long connectionId = stored.connection().id();
        if (access.mode() == AuthMode.INSTALLATION_APP) {
            Long installationId = access.installationId();
            if (installationId == null) {
                throw new IllegalStateException("Connection " + connectionId + " has no installation ID.");
            }
            return current(installationId, left);
        }
        var bearer = stored.token();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException(
                    "Connection " + connectionId + " uses a personal access token but none is stored.");
        }
        String token = bearer.token();
        return new GitHubCredential(token, GitHubLimits.user(token), null, recordedOn);
    }
}
