package de.tum.cit.aet.hephaestus.work.scm.github.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/**
 * The GraphQL client of {@link GitHubCalls} for a workspace, and when a sync slows down for GitHub's count. Only
 * {@link #forWrites} gives a client that may send a mutation.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GitHubGraphQlClientProvider {
    /** What a sync assumes before GitHub has named the real ceiling, which grows with the installation. */
    private static final int ASSUMED_LIMIT = 5000;

    private static final int CRITICAL = 100;

    /** Longer than every time that a caller here blocks for, so the caller's own time ends all attempts of a call. */
    private static final Duration LONGEST = Duration.ofSeconds(135);

    private static final Duration LONGEST_PAUSE = Duration.ofMinutes(5);

    private final GitHubCalls gitHub;

    /** @throws IllegalStateException if the scope has no active GitHub connection with a usable credential */
    public HttpGraphQlClient forScope(Long scopeId) {
        return gitHub.ofWorkspace(scopeId).graphQl(LONGEST);
    }

    /** As {@link #forScope(Long)}, for a caller that writes: a mutation asks {@code guard} first and is sent once. */
    public HttpGraphQlClient forWrites(Long scopeId, ProviderWriteGuard guard) {
        return gitHub.ofWorkspace(scopeId).graphQl(LONGEST, guard);
    }

    /** Reads through the connection that admitted the commit identity read. The caller decides about each limit. */
    public HttpGraphQlClient forCredential(long scopeId, SourceAccess credential, ProviderReply.Exchange answer) {
        var connection = credential.source().fencingToken();
        return gitHub.ofWorkspace(scopeId, connection).graphQl(LONGEST, answer);
    }

    /** A restore read must not record a credential refusal. */
    public HttpGraphQlClient forRestoreRead(SourceAccess credential) {
        if (credential.source().kind() != IntegrationKind.GITHUB)
            throw new IllegalStateException("Expected a GitHub connection");
        Long installationId = credential.source().installationId();
        if (installationId != null) return gitHub.ofInstallation(installationId).graphQl(LONGEST);
        if (credential.bearer() == null || credential.bearer().token().isBlank()) {
            throw new IllegalStateException(
                    "Connection " + credential.source().connectionId() + " has no stored token.");
        }
        return withToken(credential.bearer().token());
    }

    /** For a token that is no stored credential. If GitHub refuses it, no connection hears of it. */
    public HttpGraphQlClient withToken(String token) {
        return gitHub.ofToken(token).graphQl(LONGEST);
    }

    /** Whether a sync must stop now, so that it does not spend the last calls of the scope. */
    public boolean isRateLimitCritical(Long scopeId) {
        return getRateLimitRemaining(scopeId) < CRITICAL;
    }

    /** The calls that a sync may count on. Never show it to a person: it is a guess until GitHub names a number. */
    public int getRateLimitRemaining(Long scopeId) {
        return remaining(gitHub.limitOf(scopeId));
    }

    /** When GitHub counts from zero again, or null if that is unknown or over. */
    public @Nullable Instant getRateLimitResetAt(Long scopeId) {
        return gitHub.limitOf(scopeId).map(RateLimitSnapshot::resetAt).orElse(null);
    }

    /** Pauses the thread until GitHub counts from zero again, for five minutes at most, if few calls are left. */
    public boolean waitIfRateLimitLow(Long scopeId) throws InterruptedException {
        var count = gitHub.limitOf(scopeId);
        int remaining = remaining(count);
        Instant resetAt = count.map(RateLimitSnapshot::resetAt).orElse(null);
        if (remaining >= CRITICAL || resetAt == null) return false;
        Duration pause = Duration.between(Instant.now(), resetAt);
        if (!pause.isPositive()) return false;
        if (pause.compareTo(LONGEST_PAUSE) > 0) pause = LONGEST_PAUSE;
        log.warn(
                "Pausing for GitHub's GraphQL limit: scopeId={}, remaining={}, waitSeconds={}, resetAt={}",
                scopeId,
                remaining,
                pause.toSeconds(),
                resetAt);
        Thread.sleep(pause);
        return true;
    }

    /** A window that is over says nothing about the next one, so its count is unknown too. */
    private static int remaining(Optional<RateLimitSnapshot> count) {
        if (count.isEmpty()) return ASSUMED_LIMIT;
        Integer remaining = count.get().remaining();
        if (remaining != null) return remaining;
        Integer limit = count.get().limit();
        return limit != null ? limit : ASSUMED_LIMIT;
    }
}
