package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Restores facts still present in provider rows, never inferred lifecycle transitions. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ActivityLedgerReconciler implements ActivityLedgerRepair {
    static final int CHUNK_SIZE = 200;
    private final ActivityLedgerRepository repository;
    private final ActivityPersonWriteAdmission admission;
    private final PlatformTransactionManager transactionManager;
    private final IdentityProviderLookup providers;
    private final WorkspaceLocks workspaceLocks;
    private final SyncRunWriteCheck writeCheck;

    @Override
    public int reconcileRepository(long workspaceId, long repositoryId) {
        var owner = repository.owner(workspaceId, repositoryId).orElse(null);
        if (owner == null) return 0;
        var connectedProvider = providers.findById(owner.providerId());
        if (connectedProvider.isEmpty()) return 0;
        var provider = connectedProvider.get();
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        int inserted = 0;
        long ceiling = repository.findCeiling(repositoryId);
        long after = 0;
        while (after < ceiling) {
            var parents = repository.findChunkParents(repositoryId, after, ceiling, CHUNK_SIZE);
            if (parents.isEmpty()) break;
            long lower = after;
            long last = parents.getLast();
            // One transaction per source: each holds its own sorted set of actor locks, and two sets in one
            // transaction could deadlock with an erasure that locks them in the other order.
            for (Source source : Source.values()) {
                inserted += Objects.requireNonNull(transaction.execute(
                        status -> reconcileSource(workspaceId, repositoryId, owner, provider, source, lower, last)));
            }
            after = last;
        }
        if (inserted > 0) {
            log.info(
                    "Repaired activity ledger: workspaceId={}, repositoryId={}, inserted={}",
                    workspaceId,
                    repositoryId,
                    inserted);
        }
        return inserted;
    }

    private int reconcileSource(
            long workspaceId,
            long repositoryId,
            ActivityOwnership.Owner owner,
            IdentityProviderLookup.Provider provider,
            Source source,
            long after,
            long last) {
        var chunk = new ActivityLedgerRepository.Chunk(provider.type().name(), source.name(), after, last);
        switch (source) {
            case REPLY_REVIEW -> {
                if (holdWorkspace(workspaceId)) repository.deleteReplyEvents(workspaceId, owner, repositoryId, chunk);
            }
            case INVALID_ISSUE -> {
                if (holdWorkspace(workspaceId))
                    repository.deleteInvalidIssueEvents(workspaceId, owner, repositoryId, chunk);
            }
            case MERGED_WORK -> {
                if (holdWorkspace(workspaceId))
                    repository.deleteClosesOfMergedWork(workspaceId, owner, repositoryId, after, last);
            }
            case ISSUE, REVIEW, COMMENT, REVIEW_COMMENT -> {
                var admitted = admission.holdActors(repository.findChunkActors(repositoryId, chunk));
                if (admitted.isEmpty() || !holdWorkspace(workspaceId)) return 0;
                return repository.insertChunk(workspaceId, repositoryId, chunk, admitted, owner);
            }
        }
        return 0;
    }

    private boolean holdWorkspace(long workspaceId) {
        // Workspace erasure removes the ledger before the monitors. Wait for it before checking the captured monitor.
        if (!workspaceLocks.holdActive(workspaceId)) return false;
        writeCheck.checkWithConnection();
        return true;
    }

    private enum Source {
        INVALID_ISSUE,
        MERGED_WORK,
        ISSUE,
        REVIEW,
        REPLY_REVIEW,
        COMMENT,
        REVIEW_COMMENT
    }
}
