package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps on a connection since when its provider refuses the stored key, for the AI models page of its owner. A 401 is
 * about the key. A 403 is not: some providers send it for one model that the key may not use.
 */
@Component
@RequiredArgsConstructor
class LlmKeyRefusals {

    private static final Logger log = LoggerFactory.getLogger(LlmKeyRefusals.class);

    private final LlmConnectionRepository instanceConnections;
    private final WorkspaceLlmConnectionRepository workspaceConnections;
    private final SystemSecrets secrets;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /**
     * Reads the status that the provider answered a call with. It writes only when the answer changes what
     * {@code used} says, so a call with a working key writes nothing. The answer belongs to the caller: a write that
     * fails is logged and tried again with the next answer.
     */
    void answered(LlmModelResolver.ConnectionRef ref, LlmModelResolver.ProxyCredential used, int status) {
        boolean refused = status == 401;
        boolean accepted = status >= 200 && status < 300;
        if (used.keyRefused() ? !accepted : !refused) return;
        try {
            transactions.executeWithoutResult(ignored -> store(ref, used.apiKey(), refused ? clock.instant() : null));
        } catch (RuntimeException e) { // also a stored key that this server cannot open during a key rotation
            log.warn(
                    "Could not store whether a provider refuses the key of its connection: scope={}, connectionId={}",
                    ref.scope(),
                    ref.connectionId(),
                    e);
        }
    }

    /** An answer to a key that an administrator replaced since says nothing about the stored one. */
    private void store(LlmModelResolver.ConnectionRef ref, @Nullable String usedKey, @Nullable Instant refusedAt) {
        long id = Objects.requireNonNull(ref.connectionId());
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.INSTANCE) {
            instanceConnections
                    .findByIdForUpdate(id)
                    .filter(connection -> stores(connection.apiKey(secrets), usedKey))
                    .filter(connection -> (connection.getKeyRefusedAt() == null) == (refusedAt != null))
                    .ifPresent(connection -> instanceConnections.setKeyRefusedAt(id, refusedAt));
        } else if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null) {
            workspaceConnections
                    .findByIdAndWorkspaceIdForUpdate(id, workspaceId)
                    .filter(connection -> stores(connection.apiKey(secrets), usedKey))
                    .filter(connection -> (connection.getKeyRefusedAt() == null) == (refusedAt != null))
                    .ifPresent(connection -> workspaceConnections.setKeyRefusedAt(id, workspaceId, refusedAt));
        }
    }

    /** The resolver sends no key for a blank one. */
    private static boolean stores(@Nullable String stored, @Nullable String used) {
        return Objects.equals(stored == null || stored.isBlank() ? null : stored, used);
    }
}
