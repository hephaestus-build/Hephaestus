package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongFunction;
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
    private final SourceCredentials connections;
    private final InstallationTokens tokens;
    private final ConnectionProblemRecorder problems;

    /** @throws IllegalStateException if the workspace has no active GitHub connection */
    Function<Duration, GitHubCredential> ofWorkspace(long workspaceId) {
        var began = connections
                .withToken(workspaceId)
                .orElseThrow(() -> new IllegalStateException(
                        "Scope " + workspaceId + " is not active or has no active GitHub connection."))
                .source()
                .fencingToken();
        return ofWorkspace(workspaceId, began);
    }

    /** Follows a renewed token of {@code began}. After a disconnect or a reconnect it throws {@link ConnectionEndedException}. */
    Function<Duration, GitHubCredential> ofWorkspace(long workspaceId, ConnectionFencingToken began) {
        return follow(workspaceId, began, connections::withToken, workspaceId);
    }

    /** As {@link #ofWorkspace(long, ConnectionFencingToken)}, but neither the read nor a refusal is recorded. */
    Function<Duration, GitHubCredential> afterRestore(long workspaceId, ConnectionFencingToken began) {
        return follow(workspaceId, began, connections::withReadOnlyToken, null);
    }

    /** @param recordedOn the workspace whose connection hears of a refusal, or null */
    private Function<Duration, GitHubCredential> follow(
            long workspaceId,
            ConnectionFencingToken began,
            LongFunction<Optional<SourceAccess>> read,
            @Nullable Long recordedOn) {
        return left -> read.apply(workspaceId)
                .filter(now -> now.source().connectionId() == began.connectionId()
                        && now.source().fencingToken().lifecycleGeneration() == began.lifecycleGeneration())
                .map(now -> current(recordedOn, now, left))
                .orElseThrow(() -> new ConnectionEndedException(workspaceId));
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
        return connections.withToken(workspaceId).flatMap(access -> {
            Long installationId = access.source().installationId();
            if (installationId != null) return Optional.of(GitHubLimits.installation(installationId));
            return Optional.ofNullable(access.bearer()).map(bearer -> GitHubLimits.user(bearer.token()));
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

    private GitHubCredential current(@Nullable Long recordedOn, SourceAccess access, Duration left) {
        var source = access.source();
        if (source.kind() != IntegrationKind.GITHUB) throw new IllegalStateException("Expected a GitHub connection");
        if (source.authMode() == AuthMode.INSTALLATION_APP) {
            Long installationId = source.installationId();
            if (installationId == null) {
                throw new IllegalStateException("Connection " + source.connectionId() + " has no installation ID.");
            }
            return current(installationId, left);
        }
        if (access.bearer() == null || access.bearer().token().isBlank()) {
            throw new IllegalStateException(
                    "Connection " + source.connectionId() + " uses a personal access token but none is stored.");
        }
        String token = access.bearer().token();
        return new GitHubCredential(token, GitHubLimits.user(token), null, recordedOn);
    }
}
