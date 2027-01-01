package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Look;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.NoAnswer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Renewal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Token;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Expiry;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Failure;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.StoredToken;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
    private final InstanceWebhooks providerChanges;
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
            InstanceWebhooks providerChanges,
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
     * Whether the token does not wait for the check of every token: the provider refused it, a renewal of it has no
     * stored result, or nobody looked at it since it was stored. Nothing else asks the provider about a refused token, so
     * only this look finds it accepted again. A new token is looked at once here, also if the provider gave no answer.
     */
    boolean isDue(long workspaceId, long connectionId, TokenRenewal renewal) {
        return active(workspaceId, connectionId, renewal.kind())
                .filter(connection -> new StoredToken(
                                connection.getCredentialsReencryptionFailedAt() == null,
                                connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED),
                                connection.getConfig().tokenMetadata() != null,
                                connection.getCredentialsRenewalSentAt() != null,
                                connection.getCredentialsGeneration())
                        .lookDue(seen.get(connection.getId())))
                .isPresent();
    }

    private Optional<Connection> active(long workspaceId, long connectionId, IntegrationKind kind) {
        return connections
                .findInWorkspace(workspaceId, connectionId)
                .filter(row -> row.getState() == ConnectionState.ACTIVE
                        && row.getKind().equals(kind));
    }

    public void check(long workspaceId, TokenRenewal renewal) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "A token check requires no active database transaction");
        connections.findActive(workspaceId, renewal.kind()).ifPresent(row -> check(workspaceId, row.getId(), renewal));
    }

    void check(long workspaceId, long connectionId, TokenRenewal renewal) {
        check(workspaceId, connectionId, renewal, Duration.ZERO, null);
    }

    boolean refreshExpired(long workspaceId, ConnectionFencingToken grant, TokenRenewal renewal, Instant expiresAt) {
        if (clock.instant().isBefore(expiresAt)) return false;
        // Check and first sync can meet after downtime. Join the scheduled check on the same lock.
        check(workspaceId, grant.connectionId(), renewal, renewal.rule().longest(), grant);
        return true;
    }

    private void check(
            long workspaceId,
            long connectionId,
            TokenRenewal renewal,
            Duration wait,
            @Nullable ConnectionFencingToken expected) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "A token check requires no active database transaction");
        // A session lock has no expiry, unlike a lease: a holder that stalls before its renewal request keeps it. A
        // successor that renewed first would otherwise let the stalled request reuse the ended token, and GitLab
        // answers that reuse by ending the whole token family. A process that dies drops the lock, and a request
        // can run at the provider after its answer is given up. The stored time of the request then keeps a successor
        // back.
        locks.run(lockName(renewal.kind(), workspaceId), wait, () -> {
            var snapshot = reads.execute(status -> snapshot(workspaceId, connectionId, renewal));
            if (snapshot == null || (expected != null && !snapshot.fence().equals(expected))) return;
            if (Upkeep.renewalRuns(snapshot.renewalSentAt(), renewal.rule().longest(), clock.instant())) {
                log.info(
                        "Token check waits for the end of a renewal that has no stored result: workspaceId={}",
                        workspaceId);
                return;
            }
            seen.put(snapshot.fence().connectionId(), snapshot.fence().credentialGeneration());
            inspect(snapshot);
        });
    }

    /** The release before uses the same name, and both can run during an update. */
    private static String lockName(IntegrationKind kind, long workspaceId) {
        return kind.name().toLowerCase(Locale.ROOT) + "-token-" + workspaceId;
    }

    private @Nullable Check snapshot(long workspaceId, long connectionId, TokenRenewal renewal) {
        var connection = active(workspaceId, connectionId, renewal.kind()).orElse(null);
        if (connection == null) return null;
        return connections
                .findAccessToken(workspaceId, connection.getId())
                .map(token -> new Check(
                        renewal,
                        new Token(workspaceId, connection.getConfig(), token),
                        connection.fencingToken(),
                        clock.instant(),
                        connection.getCredentialsRenewalSentAt()))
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
                var expiry = Expiry.of(known == null ? null : known.expiresAt(), today, rule.daysBefore());
                fail(check, null, Failure.ofLook(none.refused(), expiry.expiring(), check.renewing()), none);
            }
            case Look.Accepted found -> {
                var expiry = Expiry.of(found.expiresAt(), today, rule.daysBefore());
                // A copy of the database holds the live tokens, and its renewal would end the live instance's token. So
                // silent mode and an unconfirmed address hold the renewal back, and the token shows as expiring.
                // A look that settles an earlier renewal starts none itself. Otherwise a provider that never answers a
                // renewal in time would get one with each short check.
                if (expiry.renew() && !check.renewing() && !renewalHeld(check.workspaceId())) {
                    boolean onlyHolder = isOnlyHolder(check);
                    var sent = check.sentAt(clock.instant());
                    var allowed = Objects.requireNonNull(writes.execute(status ->
                            current(check).map(connection -> onlyHolder && recordRenewalSent(sent, connection))));
                    if (allowed.isEmpty()) return;
                    if (allowed.get()) {
                        renew(sent, found, today.plusDays(rule.validityDays()));
                        return;
                    }
                    log.info(
                            "Token renewal held back, because the workspace is not known as the only holder:"
                                    + " workspaceId={}",
                            check.workspaceId());
                }
                writes.executeWithoutResult(status -> storeLook(check, found, expiry.expiring()));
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

    /**
     * Records the renewal before it is sent, so that a server that finds no result looks at the token first.
     *
     * @return false if another workspace holds the token too. The provider ends the old token at once, and a renewal by
     *     that workspace with the ended token would end the new one as well
     */
    private static boolean recordRenewalSent(Check sent, Connection connection) {
        if (!connection.isOnlyTokenHolder()) return false;
        connection.recordRenewalSent(Objects.requireNonNull(sent.renewalSentAt()));
        return true;
    }

    /** No second request: a lost answer can have ended the old token, and another renewal with it ends the family. */
    private void renew(Check check, Look.Accepted found, LocalDate expiresAt) {
        switch (answer(() -> check.renewal().renew(check.token(), expiresAt), Renewal.class)) {
            case NoAnswer none -> fail(check, found, Failure.ofRenewal(none.refused()), none);
            case Renewal.Limited _ -> fail(check, found, Failure.ofLimitedRenewal(), new NoAnswer(false, null));
            case Renewal.Renewed renewed -> {
                try {
                    writes.executeWithoutResult(status -> storeRenewal(check, found, renewed));
                } catch (RuntimeException failure) {
                    var lost = Failure.ofRenewal(false);
                    logFailure(check, lost, new NoAnswer(false, null));
                    writes.executeWithoutResult(status -> {
                        // An after-commit listener can fail after the new token is already durable.
                        if (!holds(check, renewed.credential())) storeFailure(check, found, lost);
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

    private void fail(Check check, Look.@Nullable Accepted found, Failure failure, NoAnswer none) {
        logFailure(check, failure, none);
        writes.executeWithoutResult(status -> storeFailure(check, found, failure));
    }

    /**
     * Only the status is logged: the answer of a provider and the message of an exception can contain a token. The log
     * comes before the write, which can itself fail, so an attempted renewal is always visible.
     */
    private static void logFailure(Check check, Failure failure, NoAnswer none) {
        log.warn(
                "Token check or renewal failed: kind={}, workspaceId={}, renewalAttempted={}, status={}",
                check.renewal().kind(),
                check.workspaceId(),
                failure.uncertain(),
                none.status() == null ? "-" : none.status());
    }

    private void storeLook(Check check, Look.Accepted found, boolean expiring) {
        current(check).ifPresent(connection -> {
            // The provider still accepts the token, so a renewal without a stored result did not take effect.
            connection.endRenewal();
            storeMetadata(connection, found.expiresAt(), found.issuedToBot());
            problems.observeCredential(check.workspaceId(), check.fence(), check.askedAt(), false);
            reportExpiring(connection, expiring);
        });
    }

    private void storeRenewal(Check check, Look.Accepted found, Renewal.Renewed renewed) {
        // The fence rejects a result for an earlier connection or token. The credential owner coordinates provider
        // identities before it takes its lifecycle lock.
        var original = check.token().credential();
        if (original.getClass() != renewed.credential().getClass()
                || (original instanceof OAuthToken oauth
                        && renewed.credential() instanceof OAuthToken next
                        && !oauth.appId().equals(next.appId())))
            throw new IllegalStateException("Renewal changed the credential type or app");
        var replaced = replaceToken.replace(
                check.workspaceId(),
                renewed.credential(),
                check.fence(),
                new Cause(
                        original instanceof OAuthToken ? "OAUTH_REFRESHED" : "PAT_ROTATED",
                        "SYSTEM",
                        null,
                        UUID.randomUUID().toString(),
                        "Rotated the token. The new token expires on " + renewed.expiresAt() + "."));
        if (replaced.isEmpty()) {
            storeFailure(check, found, Failure.ofRenewal(false));
            log.warn("Discarded a stale token renewal: workspaceId={}", check.workspaceId());
            return;
        }
        var connection = replaced.get().connection();
        // The provider renews a token for the same user.
        storeMetadata(connection, renewed.expiresAt(), found.issuedToBot());
        reportExpiring(connection, false);
    }

    private void storeFailure(Check check, Look.@Nullable Accepted found, Failure failure) {
        held(check).ifPresent(connection -> {
            if (failure.uncertain())
                changeLogWriter.recordSystemEvent(
                        check.workspaceId(),
                        check.fence().connectionId(),
                        check.renewal().kind().name() + "_TOKEN_ROTATION_UNCERTAIN",
                        "Rotation was attempted but its result could not be stored. Verify the token before rotating"
                                + " it again.");
            // Audit a discarded result on its original row, but never mark a replacement credential as broken.
            if (connection.getState() != ConnectionState.ACTIVE
                    || connection.getCredentialsGeneration() != check.fence().credentialGeneration()) return;
            // The time of another server's renewal stays.
            if (failure.endsRenewal()
                    && Objects.equals(check.renewalSentAt(), connection.getCredentialsRenewalSentAt()))
                connection.endRenewal();
            if (found != null
                    && connection.getLifecycleGeneration() == check.fence().lifecycleGeneration())
                storeMetadata(connection, found.expiresAt(), found.issuedToBot());
            if (failure.refused()) {
                problems.observeCredential(check.workspaceId(), check.fence(), check.askedAt(), true);
            } else if (failure.showExpiring()) {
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

    private boolean holds(Check check, AccessToken token) {
        return connections
                .findAccessToken(check.workspaceId(), check.fence().connectionId())
                .filter(token::equals)
                .isPresent();
    }

    private Optional<Connection> held(Check check) {
        changeLogWriter.holdLifecycleLock(check.workspaceId(), check.fence().connectionId());
        return connections
                .findInWorkspace(check.workspaceId(), check.fence().connectionId())
                .map(connection -> {
                    Objects.requireNonNull(entityManager).refresh(connection);
                    return connection;
                });
    }

    /**
     * The connection as the check read it. A server that lost its connection to the database also lost its lock, and then
     * the renewal of another server can run. That renewal stays as it is, and no second one starts beside it.
     */
    private Optional<Connection> current(Check check) {
        return held(check)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE
                        && check.fence().equals(connection.fencingToken())
                        && Objects.equals(check.renewalSentAt(), connection.getCredentialsRenewalSentAt()));
    }

    /** @param renewalSentAt when a renewal was sent with this token whose result is not stored */
    private record Check(
            TokenRenewal renewal,
            Token token,
            ConnectionFencingToken fence,
            Instant askedAt,
            @Nullable Instant renewalSentAt) {
        boolean renewing() {
            return renewalSentAt != null;
        }

        /** The database stores microseconds, and a later comparison needs the same value. */
        Check sentAt(Instant now) {
            return new Check(renewal, token, fence, askedAt, now.truncatedTo(ChronoUnit.MICROS));
        }

        long workspaceId() {
            return token.workspaceId();
        }
    }
}
