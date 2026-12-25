package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal.Look;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal.NoAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal.Renewal;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal.Token;
import de.tum.cit.aet.hephaestus.platform.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

/**
 * Looks at the token of a connection, stores when it ends, and renews it in time. The provider's {@link TokenRenewal}
 * sends the requests. They run without a database transaction.
 */
@Service
@ConditionalOnServerRole
@Slf4j
public class TokenRenewer {
    private final ConnectionService connections;
    private final ReplaceToken replaceToken;
    private final ConnectionChangeLogWriter changeLogWriter;
    private final ConnectionProblemRecorder problems;
    private final SharedTokens sharedTokens;
    private final Clock clock;
    private final ClusterLock locks;
    private final SilentModeQuery silentMode;
    private final ProviderChangesQuery providerChanges;
    private final TransactionTemplate reads;
    private final TransactionTemplate writes;

    /** The credentials generation of each connection whose token this server looked at. */
    private final Map<Long, Long> seen = new ConcurrentHashMap<>();

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public TokenRenewer(
            ConnectionService connections,
            ReplaceToken replaceToken,
            ConnectionChangeLogWriter changeLogWriter,
            ConnectionProblemRecorder problems,
            SharedTokens sharedTokens,
            Clock clock,
            ClusterLock locks,
            SilentModeQuery silentMode,
            ProviderChangesQuery providerChanges,
            PlatformTransactionManager transactions) {
        this.connections = connections;
        this.replaceToken = replaceToken;
        this.changeLogWriter = changeLogWriter;
        this.problems = problems;
        this.sharedTokens = sharedTokens;
        this.clock = clock;
        this.locks = locks;
        this.silentMode = silentMode;
        this.providerChanges = providerChanges;
        this.reads = new TransactionTemplate(transactions);
        this.reads.setReadOnly(true);
        this.reads.setTimeout(30);
        this.writes = new TransactionTemplate(transactions);
        this.writes.setTimeout(30);
    }

    /**
     * Whether the token does not wait for the check of every token: the provider refused it, or nobody looked at it since
     * it was stored. Nothing else asks the provider about a refused token, so only this look finds it accepted again. A
     * new token is looked at once here, also if the provider gave no answer.
     */
    boolean isDue(long workspaceId, TokenRenewal renewal) {
        return connections
                .findActive(workspaceId, renewal.kind())
                .filter(connection -> connection.getCredentialsReencryptionFailedAt() == null)
                .filter(connection -> connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED)
                        || (connection.getConfig().tokenMetadata() == null
                                && !Objects.equals(
                                        seen.get(connection.getId()), connection.getCredentialsGeneration())))
                .isPresent();
    }

    public void check(long workspaceId, TokenRenewal renewal) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "A token check requires no active database transaction");
        // A session lock has no expiry, unlike a lease: a holder that stalls before its renewal request keeps it. A
        // successor that renewed first would otherwise let the stalled request reuse the ended token, and GitLab
        // answers that reuse by ending the whole token family. A process that dies drops the lock.
        locks.run(lockName(renewal.kind(), workspaceId), Duration.ZERO, () -> {
            var snapshot = reads.execute(status -> snapshot(workspaceId, renewal));
            if (snapshot == null) return;
            seen.put(snapshot.fence().connectionId(), snapshot.fence().credentialGeneration());
            inspect(snapshot);
        });
    }

    /** The release before uses the same name, and both can run during an update. */
    private static String lockName(IntegrationKind kind, long workspaceId) {
        return kind.name().toLowerCase(Locale.ROOT) + "-token-" + workspaceId;
    }

    private @Nullable Check snapshot(long workspaceId, TokenRenewal renewal) {
        var connection = connections.findActive(workspaceId, renewal.kind()).orElse(null);
        if (connection == null) return null;
        return connections
                .findBearerToken(workspaceId, connection.getId())
                .map(token -> new Check(
                        renewal,
                        new Token(workspaceId, connection.getConfig(), token.token()),
                        connection.fencingToken()))
                .orElse(null);
    }

    /**
     * Silent mode holds the renewal, and so does a database that belongs to another public address. An answer that cannot
     * be read holds it too. The restore barrier does not: a token can expire under it.
     */
    private boolean renewalHeld(long workspaceId) {
        try {
            if (silentMode.isSilentModeEngaged()) {
                log.info("Token renewal held back by silent mode: workspaceId={}", workspaceId);
            } else if (!providerChanges.providerChangesAllowed()) {
                log.info(
                        "Token renewal waits until an instance admin confirms the public address: workspaceId={}",
                        workspaceId);
            } else {
                return false;
            }
        } catch (RuntimeException failure) {
            log.error(
                    "Token renewal held back, silent mode or the public address could not be read: workspaceId={}",
                    workspaceId,
                    failure);
        }
        return true;
    }

    private void inspect(Check check) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        var rule = check.renewal().rule();
        var known = check.token().config().tokenMetadata();
        switch (answer(() -> check.renewal().look(check.token()), Look.class)) {
            case NoAnswer none -> {
                boolean expiring = known != null && isExpiring(known.expiresAt(), today, rule);
                logFailure(check, false, none);
                writes.executeWithoutResult(status -> storeFailure(check, null, false, expiring, none));
            }
            case Look.Accepted found -> {
                boolean expiring = isExpiring(found.expiresAt(), today, rule);
                // A copy of the database holds the live tokens, and its renewal would end the live instance's token. So
                // silent mode and an unconfirmed address hold the renewal back, and the token shows as expiring.
                if (expiring && rule.daysBefore() > 0 && !renewalHeld(check.workspaceId())) {
                    boolean onlyHolder = isOnlyHolder(check);
                    var current = Objects.requireNonNull(reads.execute(status -> current(check, false)));
                    if (current.isEmpty()) return;
                    // The provider ends the old token at once. If another workspace holds it too, its renewal with the
                    // ended token would then end the new one as well.
                    if (onlyHolder && current.get().isOnlyTokenHolder()) {
                        renew(check, found, today.plusDays(rule.validityDays()));
                        return;
                    }
                    log.info(
                            "Token renewal held back, because the workspace is not known as the only holder: workspaceId={}",
                            check.workspaceId());
                }
                writes.executeWithoutResult(status -> storeLook(check, found, expiring));
            }
        }
    }

    private boolean isOnlyHolder(Check check) {
        try {
            return sharedTokens
                    .compare(check.renewal().kind())
                    .contains(check.fence().connectionId());
        } catch (RuntimeException failure) {
            log.warn(
                    "Comparison of the tokens failed: workspaceId={}, error={}",
                    check.workspaceId(),
                    failure.getClass().getSimpleName());
            return false;
        }
    }

    /** No second request: a lost answer can have ended the old token, and another renewal with it ends the family. */
    private void renew(Check check, Look.Accepted found, LocalDate expiresAt) {
        switch (answer(() -> check.renewal().renew(check.token(), expiresAt), Renewal.class)) {
            case NoAnswer none -> {
                logFailure(check, true, none);
                writes.executeWithoutResult(status -> storeFailure(check, found, true, true, none));
            }
            case Renewal.Limited _ -> {
                var none = new NoAnswer(false, null);
                logFailure(check, false, none);
                writes.executeWithoutResult(status -> storeFailure(check, found, false, true, none));
            }
            case Renewal.Renewed renewed -> {
                try {
                    writes.executeWithoutResult(status -> storeRenewal(check, found, renewed));
                } catch (RuntimeException failure) {
                    var none = new NoAnswer(false, null);
                    logFailure(check, true, none);
                    writes.executeWithoutResult(status -> {
                        // An after-commit listener can fail after the new token is already durable.
                        if (!holds(check, renewed.token())) storeFailure(check, found, true, true, none);
                    });
                }
            }
        }
    }

    private static <T> T answer(Supplier<T> request, Class<T> type) {
        try {
            return request.get();
        } catch (RuntimeException failure) {
            return type.cast(new NoAnswer(false, null));
        }
    }

    /**
     * Only the status is logged: the answer of a provider and the message of an exception can contain a token. The log
     * comes before the write, which can itself fail, so an attempted renewal is always visible.
     */
    private static void logFailure(Check check, boolean attempted, NoAnswer none) {
        log.warn(
                "Token check or renewal failed: kind={}, workspaceId={}, renewalAttempted={}, status={}",
                check.renewal().kind(),
                check.workspaceId(),
                attempted,
                none.status() == null ? "-" : none.status());
    }

    private void storeLook(Check check, Look.Accepted found, boolean expiring) {
        current(check, true).ifPresent(connection -> {
            storeMetadata(connection, found.expiresAt(), found.issuedToBot());
            problems.observeCredential(
                    connection.getKind(), check.workspaceId(), check.token().value(), false);
            reportExpiring(connection, expiring);
        });
    }

    private void storeRenewal(Check check, Look.Accepted found, Renewal.Renewed renewed) {
        // The fence rejects a result for an earlier connection or token. The credential owner coordinates provider
        // identities before it takes its lifecycle lock.
        var replaced = replaceToken.replace(
                check.workspaceId(),
                new BearerToken(
                        renewed.token(), renewed.expiresAt().atStartOfDay().toInstant(ZoneOffset.UTC)),
                check.fence(),
                new Cause(
                        "PAT_ROTATED",
                        "SYSTEM",
                        null,
                        UUID.randomUUID().toString(),
                        "Rotated the token. The new token expires on " + renewed.expiresAt() + "."));
        if (replaced.isEmpty()) {
            storeFailure(check, found, true, true, new NoAnswer(false, null));
            log.warn("Discarded a stale token renewal: workspaceId={}", check.workspaceId());
            return;
        }
        var connection = replaced.get().connection();
        // The provider renews a token for the same user.
        storeMetadata(connection, renewed.expiresAt(), found.issuedToBot());
        reportExpiring(connection, false);
    }

    private void storeFailure(
            Check check, Look.@Nullable Accepted found, boolean attempted, boolean expiring, NoAnswer none) {
        held(check).ifPresent(connection -> {
            if (attempted)
                changeLogWriter.recordSystemEvent(
                        check.workspaceId(),
                        check.fence().connectionId(),
                        check.renewal().kind().name() + "_TOKEN_ROTATION_UNCERTAIN",
                        "Rotation was attempted but its result could not be stored. Verify the token before rotating it again.");
            // Audit a discarded result on its original row, but never mark a replacement credential as broken.
            if (connection.getState() != ConnectionState.ACTIVE
                    || connection.getCredentialsGeneration() != check.fence().credentialGeneration()) return;
            if (found != null
                    && connection.getLifecycleGeneration() == check.fence().lifecycleGeneration())
                storeMetadata(connection, found.expiresAt(), found.issuedToBot());
            if (none.refused()) {
                problems.observeCredential(
                        connection.getKind(), check.workspaceId(), check.token().value(), true);
            } else if (expiring) {
                reportExpiring(connection, true);
            }
        });
    }

    private void storeMetadata(Connection connection, @Nullable LocalDate expiresAt, @Nullable Boolean issuedToBot) {
        connection.setConfig(
                connection.getConfig().withTokenMetadata(new TokenMetadata(expiresAt, clock.instant(), issuedToBot)));
    }

    private void reportExpiring(Connection connection, boolean expiring) {
        problems.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.CREDENTIAL_EXPIRING, !expiring);
    }

    private boolean holds(Check check, String token) {
        return connections
                .findBearerToken(check.workspaceId(), check.fence().connectionId())
                .filter(stored -> stored.token().equals(token))
                .isPresent();
    }

    private Optional<Connection> held(Check check) {
        changeLogWriter.holdLifecycleLock(check.workspaceId(), check.fence().connectionId());
        return readConnection(check);
    }

    private Optional<Connection> readConnection(Check check) {
        return connections
                .findInWorkspace(check.workspaceId(), check.fence().connectionId())
                .map(connection -> {
                    Objects.requireNonNull(entityManager).refresh(connection);
                    return connection;
                });
    }

    private Optional<Connection> current(Check check, boolean lock) {
        return (lock ? held(check) : readConnection(check))
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE
                        && check.fence().equals(connection.fencingToken()));
    }

    private static boolean isExpiring(@Nullable LocalDate expiry, LocalDate today, TokenRenewal.Rule rule) {
        return expiry != null && !expiry.isAfter(today.plusDays(Math.max(0, rule.daysBefore())));
    }

    private record Check(TokenRenewal renewal, Token token, ConnectionFencingToken fence) {
        long workspaceId() {
            return token.workspaceId();
        }
    }
}
