package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabSyncSetup;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.RotatedToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.TokenInfo;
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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Token HTTP calls run without a database transaction; a cluster lock serializes scheduler and initialization checks. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@Slf4j
public class GitLabTokenLifecycleService implements CapabilityImplementation, GitLabSyncSetup {
    private final ConnectionService connections;
    private final ReplaceToken replaceToken;
    private final ConnectionChangeLogWriter changeLogWriter;
    private final GitLabTokenRotationClient rotationClient;
    private final GitLabCredentialHealth health;
    private final SharedTokens sharedTokens;
    private final GitLabTokenRotationProperties rotation;
    private final Clock clock;
    private final ClusterLock locks;
    private final SilentModeQuery silentMode;
    private final ProviderChangesQuery providerChanges;
    private final TransactionTemplate reads;
    private final TransactionTemplate writes;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public GitLabTokenLifecycleService(
            ConnectionService connections,
            ReplaceToken replaceToken,
            ConnectionChangeLogWriter changeLogWriter,
            GitLabTokenRotationClient rotationClient,
            GitLabCredentialHealth health,
            SharedTokens sharedTokens,
            GitLabTokenRotationProperties rotation,
            Clock clock,
            ClusterLock locks,
            SilentModeQuery silentMode,
            ProviderChangesQuery providerChanges,
            PlatformTransactionManager transactions) {
        this.connections = connections;
        this.replaceToken = replaceToken;
        this.changeLogWriter = changeLogWriter;
        this.rotationClient = rotationClient;
        this.health = health;
        this.sharedTokens = sharedTokens;
        this.rotation = rotation;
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

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Capability capability() {
        return Capability.TOKEN_REFRESH;
    }

    @Override
    public void rotateTokenIfNeeded(long workspaceId) {
        check(workspaceId);
    }

    public void check(long workspaceId) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("GitLab token inspection requires no active database transaction");
        // A session lock has no expiry, unlike a lease: a holder that stalls before its rotation request keeps it. A
        // successor that rotated first would otherwise let the stalled request reuse the revoked token, and GitLab
        // answers that reuse by revoking the whole token family. A process that dies drops the lock.
        locks.run("gitlab-token-" + workspaceId, Duration.ZERO, () -> {
            var snapshot = reads.execute(status -> snapshot(workspaceId));
            if (snapshot != null) inspect(snapshot);
        });
    }

    private @Nullable Check snapshot(long workspaceId) {
        var candidate = connections.findActive(workspaceId, IntegrationKind.GITLAB);
        if (candidate.isEmpty() || !(candidate.get().getConfig() instanceof GitLabConfig config)) return null;
        var connection = candidate.get();
        var token = connections.findBearerToken(workspaceId, connection.getId());
        if (token.isEmpty()) return null;
        return new Check(
                new Credentials(
                        workspaceId,
                        GitLabCalls.serverUrlOf(config.serverUrl()),
                        token.get().token()),
                connection.fencingToken(),
                config);
    }

    /**
     * Silent mode holds the rotation, and so does a database that belongs to another public address. An answer that
     * cannot be read holds it too. The restore barrier does not: a token can expire under it.
     */
    private boolean rotationHeld(long workspaceId) {
        try {
            if (silentMode.isSilentModeEngaged()) {
                log.info("GitLab token rotation held back by silent mode: workspaceId={}", workspaceId);
            } else if (!providerChanges.providerChangesAllowed()) {
                log.info(
                        "GitLab token rotation waits until an instance admin confirms the public address: workspaceId={}",
                        workspaceId);
            } else {
                return false;
            }
        } catch (RuntimeException failure) {
            log.error(
                    "GitLab token rotation held back, silent mode or the public address could not be read: workspaceId={}",
                    workspaceId,
                    failure);
        }
        return true;
    }

    private void inspect(Check check) {
        long workspaceId = check.credentials().workspaceId();
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        int threshold = rotation.thresholdDays();
        boolean expiring = check.config().tokenMetadata() != null
                && isExpiring(check.config().tokenMetadata().expiresAt(), today, threshold);
        boolean attempted = false;
        TokenInfo inspected = null;
        RotatedToken completed = null;
        try {
            var info = rotationClient.probe(check.credentials());
            inspected = info;
            expiring = isExpiring(info.expiresAt(), today, threshold);
            RotatedToken rotated = null;
            // A copy of the database holds the live tokens, and its rotation would revoke the live instance's
            // token. So silent mode and an unconfirmed address hold rotation back, and the token shows as expiring.
            if (expiring && threshold > 0 && !rotationHeld(workspaceId)) {
                var onlyHolders = sharedTokens.compare(IntegrationKind.GITLAB);
                var current = Objects.requireNonNull(reads.execute(status -> current(check, false)));
                if (current.isEmpty()) return;
                // GitLab ends the old token at once. If another workspace holds it too, its rotation with the ended
                // token would then end the new one as well.
                if (onlyHolders.contains(check.fence().connectionId())
                        && current.get().isOnlyTokenHolder()) {
                    // No retry: a lost response may have revoked the old token. Re-rotation revokes its whole family.
                    attempted = true;
                    rotated = rotationClient.rotateToken(check.credentials(), today.plusDays(rotation.validityDays()));
                } else {
                    log.info(
                            "GitLab token rotation held back, because the workspace is not known as the only holder: workspaceId={}",
                            workspaceId);
                }
            }
            completed = rotated;
            var result = rotated;
            boolean expiry = expiring;
            writes.executeWithoutResult(status -> finish(check, info, result, expiry));
        } catch (RuntimeException failure) {
            // A limit ends the rotation before GitLab changes the token.
            boolean rotationAttempted = attempted && !(failure instanceof ProviderReply.ThrottleException);
            boolean expiry = expiring;
            var info = inspected;
            var result = completed;
            Integer httpStatus = failure instanceof WebClientResponseException response
                    ? response.getStatusCode().value()
                    : null;
            Signal signal = httpStatus != null && httpStatus == 401
                    ? Signal.REFUSED
                    : rotationAttempted || expiry ? Signal.EXPIRING : Signal.NONE;
            // Log only the integer status: provider responses and exception messages can contain a token. Log before
            // the recovery write, which can itself fail, so an attempted rotation is always visible.
            log.warn(
                    "GitLab token inspection or rotation failed: workspaceId={}, rotationAttempted={}, status={}",
                    workspaceId,
                    rotationAttempted,
                    httpStatus == null ? "-" : httpStatus);
            writes.executeWithoutResult(status -> recordFailure(check, info, result, rotationAttempted, signal));
        }
    }

    private void finish(Check check, TokenInfo info, @Nullable RotatedToken rotated, boolean expiring) {
        long workspaceId = check.credentials().workspaceId();
        Optional<Connection> admitted;
        if (rotated != null) {
            // The fence rejects a result after the lease. The credential owner coordinates provider identities before
            // taking its lifecycle lock.
            admitted = replaceToken
                    .replace(
                            workspaceId,
                            new BearerToken(
                                    rotated.token(),
                                    rotated.expiresAt().atStartOfDay().toInstant(ZoneOffset.UTC)),
                            check.fence(),
                            new Cause(
                                    "PAT_ROTATED",
                                    "SYSTEM",
                                    null,
                                    UUID.randomUUID().toString(),
                                    "Rotated the token. The new token expires on " + rotated.expiresAt() + "."))
                    .map(replacement -> replacement.connection());
        } else admitted = current(check, true);
        if (admitted.isEmpty()) {
            if (rotated != null) {
                recordFailure(check, info, rotated, true, Signal.EXPIRING);
                log.warn("Discarded a stale GitLab rotation result: workspaceId={}", workspaceId);
            }
            return;
        }
        var connection = admitted.get();
        var config = (GitLabConfig) connection.getConfig();
        connection.setConfig(config.withTokenMetadata(
                new TokenMetadata(rotated == null ? info.expiresAt() : rotated.expiresAt(), clock.instant())));
        if (rotated == null) health.observe(workspaceId, check.credentials().token(), false);
        health.expiring(workspaceId, rotated == null && expiring);
    }

    private void recordFailure(
            Check check, @Nullable TokenInfo info, @Nullable RotatedToken completed, boolean attempted, Signal signal) {
        held(check).ifPresent(connection -> {
            long workspaceId = check.credentials().workspaceId();
            // An after-commit listener can fail after the returned credential is already durable.
            if (completed != null
                    && connections
                            .findBearerToken(workspaceId, connection.getId())
                            .map(token -> token.token().equals(completed.token()))
                            .orElse(false)) return;
            if (attempted)
                changeLogWriter.recordSystemEvent(
                        workspaceId,
                        connection.getId(),
                        "GITLAB_TOKEN_ROTATION_UNCERTAIN",
                        "Rotation was attempted but its result could not be stored. Verify the token before rotating it again.");
            // Audit a discarded result on its original row, but never mark a replacement credential as broken.
            if (connection.getState() != ConnectionState.ACTIVE
                    || connection.getCredentialsGeneration() != check.fence().credentialGeneration()) return;
            if (info != null
                    && connection.getLifecycleGeneration() == check.fence().lifecycleGeneration()
                    && connection.getConfig() instanceof GitLabConfig config)
                connection.setConfig(config.withTokenMetadata(new TokenMetadata(info.expiresAt(), clock.instant())));
            switch (signal) {
                case REFUSED -> health.observe(workspaceId, check.credentials().token(), true);
                case EXPIRING -> health.expiring(workspaceId, true);
                case NONE -> {}
            }
        });
    }

    private Optional<Connection> held(Check check) {
        long workspaceId = check.credentials().workspaceId();
        changeLogWriter.holdLifecycleLock(workspaceId, check.fence().connectionId());
        return readConnection(check);
    }

    private Optional<Connection> readConnection(Check check) {
        return connections
                .findInWorkspace(
                        check.credentials().workspaceId(), check.fence().connectionId())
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

    private static boolean isExpiring(@Nullable LocalDate expiry, LocalDate today, int threshold) {
        return expiry != null && !expiry.isAfter(today.plusDays(Math.max(0, threshold)));
    }

    private record Check(Credentials credentials, ConnectionFencingToken fence, GitLabConfig config) {}

    /** The credential health a failed check reports for the token it inspected. */
    private enum Signal {
        REFUSED,
        EXPIRING,
        NONE
    }
}
