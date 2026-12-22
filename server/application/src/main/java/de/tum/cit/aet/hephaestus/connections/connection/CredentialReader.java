package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.async.CredentialReadabilityExecutor;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one way a read path turns a connection's stored credential into plaintext. A credential the
 * configured keys cannot read is recorded on the connection and surfaces as
 * {@link CredentialUnreadableException} rather than as an unexplained server error; a credential
 * that reads again clears the record. A key version this server holds no key for is an instance
 * fault and passes through untouched, as it does for the rotation job.
 *
 * <p>Every decryption failure other than a missing key is treated the same way: a truncated or
 * unsupported ciphertext, an authentication failure under the configured keys and an undeserializable
 * bundle are each a property of the stored row against this server, and only rewriting the row or
 * restoring the key it was written with changes any of them.
 *
 * <p>The record is written by a conditional update bound to the exact ciphertext that failed, so a
 * credential replaced between the failed read and the write is never marked, and it is handed to
 * {@link CredentialReadabilityExecutor} rather than run on the caller's thread, so a burst of failing
 * reads never holds two pooled connections each and a stalled database never delays the answer. It
 * skips a row another transaction holds locked rather than waiting, and a failure to write it is
 * logged; neither ever replaces the answer.
 */
@Service
public class CredentialReader {

    private static final Logger log = LoggerFactory.getLogger(CredentialReader.class);

    private final ConnectionRepository connectionRepository;
    private final CredentialBundleConverter converter;
    private final TransactionTemplate markTransaction;
    private final TaskExecutor recorder;
    private final Clock clock;

    public CredentialReader(
            ConnectionRepository connectionRepository,
            CredentialBundleConverter converter,
            PlatformTransactionManager transactionManager,
            @Qualifier(CredentialReadabilityExecutor.BEAN_NAME) TaskExecutor recorder,
            Clock clock) {
        this.connectionRepository = connectionRepository;
        this.converter = converter;
        this.markTransaction = new TransactionTemplate(transactionManager);
        this.markTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.recorder = recorder;
        this.clock = clock;
    }

    /**
     * The credential for every use but provider teardown. A disconnected connection keeps its credential only
     * until {@link ProviderTeardown} revokes it at the provider, so for that connection this is empty.
     */
    public Optional<CredentialBundle> credentialsOf(Connection connection) {
        if (connection.getState() == IntegrationState.UNINSTALLED) {
            return Optional.empty();
        }
        return read(connection, true);
    }

    /** A restore read must leave credential health unchanged, including on failure. */
    Optional<CredentialBundle> readWithoutRecording(Connection connection) {
        return connection.getState() == IntegrationState.UNINSTALLED ? Optional.empty() : read(connection, false);
    }

    /** Reads a bearer token for the named installation if it is still active in this workspace. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind, String instanceKey) {
        return connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, instanceKey)
                .filter(connection -> connection.getState() == IntegrationState.ACTIVE)
                .flatMap(this::credentialsOf)
                .filter(BearerToken.class::isInstance)
                .map(BearerToken.class::cast);
    }

    public record BoundBot(String userId, BearerToken credential) {}

    /** One credential snapshot from the pinned active installation, including its verified bot user. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<BoundBot> findActiveSlackBot(long workspaceId, long connectionId, String teamId) {
        return connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getKind() == IntegrationKind.SLACK)
                .flatMap(connection -> slackBot(connection, teamId, true));
    }

    /** The verified bot for restore, without changing the credential's readability status. */
    @Transactional(readOnly = true)
    public Optional<BoundBot> findActiveSlackBot(long workspaceId, String teamId) {
        return connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, IntegrationKind.SLACK, teamId)
                .flatMap(connection -> slackBot(connection, teamId, false));
    }

    private Optional<BoundBot> slackBot(Connection connection, String teamId, boolean recordReadability) {
        if (connection.getState() != IntegrationState.ACTIVE
                || !teamId.equals(connection.getInstanceKey())
                || !(connection.getConfig() instanceof ConnectionConfig.SlackConfig config)
                || !teamId.equals(config.teamId())
                || config.botUserId() == null) {
            return Optional.empty();
        }
        String botUserId = config.botUserId();
        var credentials = recordReadability ? credentialsOf(connection) : connection.credentials(converter);
        return credentials.flatMap(bundle ->
                bundle instanceof BearerToken token ? Optional.of(new BoundBot(botUserId, token)) : Optional.empty());
    }

    /** The credential a disconnect retained, read only to remove what it controls at the provider. */
    public Optional<CredentialBundle> retainedForTeardown(Connection connection) {
        return read(connection, true);
    }

    private Optional<CredentialBundle> read(Connection connection, boolean recordReadability) {
        byte[] ciphertext = connection.getCredentialsEncrypted();
        try {
            Optional<CredentialBundle> credentials = connection.credentials(converter);
            if (recordReadability && ciphertext != null && connection.getCredentialsRotationFailedAt() != null) {
                Long id = connection.getId();
                Long workspaceId = connection.getWorkspace().getId();
                record(() -> connectionRepository.markCredentialsReadable(id, workspaceId, ciphertext));
            }
            return credentials;
        } catch (MissingCredentialKeyException unconfiguredKey) {
            throw unconfiguredKey;
        } catch (EncryptionException undecryptable) {
            Long id = connection.getId();
            if (recordReadability && id != null && ciphertext != null) {
                Long workspaceId = connection.getWorkspace().getId();
                Instant now = clock.instant();
                record(() -> connectionRepository.markCredentialsUnreadable(id, workspaceId, ciphertext, now));
            }
            throw new CredentialUnreadableException(id == null ? -1 : id, connection.getKind(), undecryptable);
        }
    }

    /** Runs the update in a transaction of its own, and logs rather than replaces the caller's answer. */
    private void record(Runnable update) {
        recorder.execute(() -> {
            try {
                markTransaction.executeWithoutResult(status -> update.run());
            } catch (RuntimeException e) {
                log.warn("Could not record the readability of a stored credential", e);
            }
        });
    }
}
