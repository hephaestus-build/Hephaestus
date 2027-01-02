package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.StoredToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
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
 * {@link CredentialReadabilityConfiguration#EXECUTOR} rather than run on the caller's thread, so a burst of failing
 * reads never holds two pooled connections each and a stalled database never delays the answer. It
 * skips a row another transaction holds locked rather than waiting, and a failure to write it is
 * logged; neither ever replaces the answer.
 */
@Service
@OwnerScope.StoredOwnerOperation
class CredentialReader {

    private static final Logger log = LoggerFactory.getLogger(CredentialReader.class);

    private final ConnectionRepository connectionRepository;
    private final CredentialBundleConverter converter;
    private final ActorPlaces places;
    private final TransactionTemplate markTransaction;
    private final TaskExecutor recorder;
    private final Clock clock;

    public CredentialReader(
            ConnectionRepository connectionRepository,
            CredentialBundleConverter converter,
            ActorPlaces places,
            PlatformTransactionManager transactionManager,
            @Qualifier(CredentialReadabilityConfiguration.EXECUTOR) TaskExecutor recorder,
            Clock clock) {
        this.connectionRepository = connectionRepository;
        this.converter = converter;
        this.places = places;
        this.markTransaction = new TransactionTemplate(transactionManager);
        this.markTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.recorder = recorder;
        this.clock = clock;
    }

    /**
     * The credential for every use but removal at a provider. A disconnected connection keeps its credential only
     * until {@link ConnectionProviderResourceCleanup} revokes it at the provider, so for that connection this is empty.
     */
    public Optional<CredentialBundle> credentialsOf(Connection connection) {
        if (connection.getState() == ConnectionState.DISCONNECTED) {
            return Optional.empty();
        }
        return read(connection, true);
    }

    /** A restore read must leave credential health unchanged, including on failure. */
    public Optional<CredentialBundle> readWithoutRecording(Connection connection) {
        return connection.getState() == ConnectionState.DISCONNECTED ? Optional.empty() : read(connection, false);
    }

    /**
     * Names the token that is stored now, also when a server stored it that does not know the digest. A token that
     * cannot be read keeps the name that it has, so one bad row stops nobody else.
     */
    @Nullable
    String tokenDigest(IntegrationKind kind, StoredToken stored) {
        return readableTokenDigest(kind, stored, stored.getTokenDigest());
    }

    /**
     * Names the token that is stored now, or null if this server cannot read it. The digest beside it can be older than the
     * token, so it is no proof that two tokens differ.
     */
    @Nullable
    String readTokenDigest(IntegrationKind kind, StoredToken stored) {
        return readableTokenDigest(kind, stored, null);
    }

    private @Nullable String readableTokenDigest(
            IntegrationKind kind, StoredToken stored, @Nullable String ifUnreadable) {
        try {
            return Connection.credentialOf(stored, kind, converter) instanceof AccessToken token
                    ? TokenDigest.of(token.renewalSecret())
                    : null;
        } catch (RuntimeException unreadable) {
            log.warn(
                    "Could not read a stored token to compare it: workspaceId={}, error={}",
                    stored.getWorkspaceId(),
                    unreadable.getClass().getSimpleName());
            return ifUnreadable;
        }
    }

    /** The credential a disconnect retained, read only to remove what it controls at the provider. */
    public Optional<CredentialBundle> retainedForRemoval(Connection connection) {
        return read(connection, true);
    }

    private Optional<CredentialBundle> read(Connection connection, boolean recordReadability) {
        byte[] ciphertext = connection.getCredentialsEncrypted();
        try {
            Optional<CredentialBundle> credentials = connection.credentials(converter);
            if (recordReadability && ciphertext != null && connection.getCredentialsReencryptionFailedAt() != null) {
                Long id = connection.getId();
                long workspaceId = connection.getWorkspaceId();
                record(workspaceId, () -> connectionRepository.markCredentialsReadable(id, workspaceId, ciphertext));
            }
            return credentials;
        } catch (MissingCredentialKeyException unconfiguredKey) {
            throw unconfiguredKey;
        } catch (EncryptionException undecryptable) {
            Long id = connection.getId();
            if (recordReadability && id != null && ciphertext != null) {
                long workspaceId = connection.getWorkspaceId();
                Instant now = clock.instant();
                record(
                        workspaceId,
                        () -> connectionRepository.markCredentialsUnreadable(id, workspaceId, ciphertext, now));
            }
            throw new CredentialUnreadableException(id == null ? -1 : id, connection.getKind(), undecryptable);
        }
    }

    /**
     * Runs the update in a transaction of its own, and logs rather than replaces the caller's answer. A removal reads the
     * credential of another workspace than the one that its caller bound.
     */
    private void record(long workspaceId, Runnable update) {
        recorder.execute(() -> {
            try {
                markTransaction.executeWithoutResult(
                        status -> places.inOwnWorkspaces(List.of(workspaceId), _ -> update.run()));
            } catch (RuntimeException e) {
                log.warn("Could not record the readability of a stored credential", e);
            }
        });
    }
}
