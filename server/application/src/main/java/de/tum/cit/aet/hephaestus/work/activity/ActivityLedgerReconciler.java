package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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
    private final WorkspaceActorSelector actors;
    private final IdentityProviderLookup providers;
    private final WorkspaceLocks workspaceLocks;
    private final SourceWrites sourceWrites;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int correctCommitActors(long resolutionId) {
        var admitted = admission.holdActors(repository.findCorrectedCommitAuthors(resolutionId));
        return repository.correctCommitActors(resolutionId, admitted);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int clearErasedCommitActors(List<Long> commitIds) {
        return commitIds.isEmpty() ? 0 : repository.clearErasedCommitActors(commitIds);
    }

    @Override
    public int reconcileRepository(long workspaceId, long repositoryId) {
        var connectedProvider = actors.connectedProviderId(workspaceId).flatMap(providers::findById);
        if (connectedProvider.isEmpty()) return 0;
        var provider = connectedProvider.get();
        if (!repository.isMonitored(workspaceId, repositoryId, provider.id())) return 0;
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
                        status -> reconcileSource(workspaceId, repositoryId, provider, source, lower, last)));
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
            IdentityProviderLookup.Provider provider,
            Source source,
            long after,
            long last) {
        var chunk = new ActivityLedgerRepository.Chunk(provider.type().name(), source.name(), after, last);
        if (source == Source.REPLY_REVIEW) {
            sourceWrites.checkWithConnection();
            repository.deleteReplyEvents(workspaceId, repositoryId, chunk);
            return 0;
        }
        if (source == Source.INVALID_ISSUE) {
            sourceWrites.checkWithConnection();
            repository.deleteInvalidIssueEvents(workspaceId, repositoryId, chunk);
            return 0;
        }
        if (source == Source.MERGED_WORK) {
            sourceWrites.checkWithConnection();
            repository.deleteClosesOfMergedWork(workspaceId, repositoryId, after, last);
            return 0;
        }
        var candidates = repository.findChunkActors(repositoryId, chunk);
        var admitted = admission.holdActors(candidates);
        if (admitted.isEmpty()) return 0;
        // An erasure of the workspace's mirror locks the workspace first and deletes the activity before the monitors.
        // The other workspaces of the repository keep its rows, so only this check keeps the repair from restoring
        // them.
        if (!workspaceLocks.holdActive(workspaceId)
                || !repository.isMonitored(workspaceId, repositoryId, provider.id())) return 0;
        sourceWrites.checkWithConnection();
        return repository.insertChunk(workspaceId, repositoryId, chunk, admitted);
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
