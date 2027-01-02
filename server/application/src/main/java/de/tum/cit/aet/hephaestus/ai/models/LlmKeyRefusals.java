package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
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
@OwnerScope.StoredOwnerOperation
class LlmKeyRefusals {

    private static final Logger log = LoggerFactory.getLogger(LlmKeyRefusals.class);

    private final LlmConnectionRepository instanceConnections;
    private final WorkspaceLlmConnectionRepository workspaceConnections;
    private final SystemSecrets secrets;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final OwnerScope owners;

    /**
     * Reads the status that the provider answered a call with. It compares the answer with the stored state of
     * now, because other calls can answer while this one waits for its turn. A call with a working key writes nothing.
     * The answer belongs to the caller: a failure here is logged, and the next answer tries again.
     */
    void answered(LlmModelResolver.ConnectionRef ref, LlmModelResolver.ProviderCredential used, int status) {
        boolean refused = status == 401;
        boolean accepted = status >= 200 && status < 300;
        if (!refused && !accepted) return;
        try {
            if (Boolean.TRUE.equals(transactions.execute(ignored -> isRefused(ref))) == refused) return;
            transactions.executeWithoutResult(ignored -> store(ref, used, refused ? clock.instant() : null));
        } catch (RuntimeException e) { // also a stored key that this server cannot open during a key rotation
            log.warn(
                    "Could not store whether a provider refuses the key of its connection: scope={}, connectionId={}",
                    ref.scope(),
                    ref.connectionId(),
                    e);
        }
    }

    private boolean isRefused(LlmModelResolver.ConnectionRef ref) {
        long id = Objects.requireNonNull(ref.connectionId());
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.INSTANCE)
            return instanceConnections.existsByIdAndKeyRefusedAtIsNotNull(id);
        if (workspaceId == null) return false;
        owners.keepWorkspaceJob(workspaceId);
        return workspaceConnections.existsByIdAndWorkspaceIdAndKeyRefusedAtIsNotNull(id, workspaceId);
    }

    /** An answer to a key that an administrator replaced since says nothing about the stored one. */
    private void store(
            LlmModelResolver.ConnectionRef ref, LlmModelResolver.ProviderCredential used, @Nullable Instant refusedAt) {
        long id = Objects.requireNonNull(ref.connectionId());
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.INSTANCE) {
            instanceConnections
                    .findByIdForUpdate(id)
                    .filter(connection -> used.sent(connection.apiKey(secrets)))
                    .filter(connection -> (connection.getKeyRefusedAt() == null) == (refusedAt != null))
                    .ifPresent(connection -> instanceConnections.setKeyRefusedAt(id, refusedAt));
        } else if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null) {
            owners.keepWorkspaceJob(workspaceId);
            workspaceConnections
                    .findByIdAndWorkspaceIdForUpdate(id, workspaceId)
                    .filter(connection -> used.sent(connection.apiKey(secrets)))
                    .filter(connection -> (connection.getKeyRefusedAt() == null) == (refusedAt != null))
                    .ifPresent(connection -> workspaceConnections.setKeyRefusedAt(id, workspaceId, refusedAt));
        }
    }
}
