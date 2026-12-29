package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * Retry-once façade over {@link OutlineMirrorTransactions} — the seam the mirror is written through.
 *
 * <p>Both mirror rows carry a {@code @Version} column because they have concurrent writers that nothing
 * serializes per workspace (a webhook refresh versus a mid-flight reconcile; an admin PATCH versus a sync kick).
 * Without it, the loser's full-column save silently clobbers the winner.
 *
 * <p>The retry re-runs the whole unit of work in a <em>fresh</em> transaction rather than re-saving inside the
 * failed one: an optimistic-lock failure marks its transaction rollback-only, so a same-transaction retry could
 * never commit and would quietly lose the write. Re-running re-reads the row at its current version and re-applies
 * the mutation; the mutations are pure functions of already-fetched payload, so a replay costs no extra API call.
 *
 * <p>A document that loses twice raises the conflict: the delivery of that document is then tried again, and a sync
 * pass, also one that a delivery started, tries the collection again at its end ({@link OutlineDocumentSyncService}).
 *
 * <p>A conflict on the bookkeeping of a collection fails a delivery, and the inbox gives it again. In a pass that a
 * delivery started, a conflict on the result of a collection makes that collection PENDING instead. If PENDING loses
 * twice too, the delivery fails: a collection that was COMPLETE would stay so, and no job of the waiting collections would take it. A job goes
 * on without the write, because the next full pass writes it again.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineMirrorWriter {

    private static final Logger log = LoggerFactory.getLogger(OutlineMirrorWriter.class);

    private final OutlineMirrorTransactions transactions;

    public OutlineMirrorWriter(OutlineMirrorTransactions transactions) {
        this.transactions = transactions;
    }

    /**
     * Upsert one mirrored document. See {@link OutlineMirrorTransactions#upsertDocument}.
     *
     * @return the written or previously committed snapshot, or {@code null} when the grant ended, that row was
     *         erased, or its collection is not registered
     * @throws ObjectOptimisticLockingFailureException if the write lost the race twice, or could not take the lock twice
     */
    public @Nullable OutlineDocumentSnapshot upsertDocument(
            DocumentGrant grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventSteps attempt) {
        return retryOnce(
                () -> transactions.upsertDocument(grant, documentId, sourceUpdatedAt, mutator, attempt), documentId);
    }

    /**
     * Update an existing mirrored document (tombstone / archive stamp). See
     * {@link OutlineMirrorTransactions#updateDocument}.
     *
     * @return the snapshot of the written row, or {@code null} when the grant ended or the row was already gone
     * @throws ObjectOptimisticLockingFailureException if the write lost the race twice
     */
    public @Nullable OutlineDocumentSnapshot updateDocument(
            DocumentGrant grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventSteps attempt) {
        return retryOnce(
                () -> transactions.updateDocument(grant, documentId, sourceUpdatedAt, mutator, attempt), documentId);
    }

    /** Update a registered collection's bookkeeping. See {@link OutlineMirrorTransactions#updateCollection}. */
    public void updateCollection(
            DocumentGrant grant,
            String collectionId,
            String purpose,
            Consumer<OutlineCollection> mutator,
            EventSteps attempt) {
        try {
            retryOnce(
                    () -> {
                        transactions.updateCollection(grant, collectionId, purpose, mutator, attempt);
                        return null;
                    },
                    collectionId);
        } catch (ObjectOptimisticLockingFailureException stillContended) {
            if (attempt.eventReceipt() != null) throw stillContended;
            log.warn("outline.sync: collection {} lost the optimistic-lock retry too — skipping", collectionId);
        }
    }

    /** See {@link OutlineMirrorTransactions#endEvents}. */
    public void endEvents(WorkspaceConnectionRef source, String resource, String id, EventSteps attempt) {
        transactions.endEvents(source, resource, id, attempt);
    }

    /**
     * See {@link OutlineMirrorTransactions#clearDocument}.
     *
     * @throws ObjectOptimisticLockingFailureException if the write lost the race twice
     */
    public void clearDocument(
            WorkspaceConnectionRef source,
            String documentId,
            @Nullable Instant deletedAt,
            @Nullable String collectionId,
            EventSteps attempt) {
        retryOnce(
                () -> {
                    transactions.clearDocument(source, documentId, deletedAt, collectionId, attempt);
                    return null;
                },
                documentId);
    }

    /**
     * See {@link OutlineMirrorTransactions#markCollectionDeleted}.
     *
     * @throws ObjectOptimisticLockingFailureException if the write lost the race twice
     */
    public void markCollectionDeleted(WorkspaceConnectionRef source, String collectionId, EventSteps attempt) {
        retryOnce(
                () -> {
                    transactions.markCollectionDeleted(source, collectionId, attempt);
                    return null;
                },
                collectionId);
    }

    public boolean evictBodies(DocumentGrant grant, List<Long> ids) {
        return transactions.evictBodies(grant, ids);
    }

    /** The staleness drop. See {@link OutlineMirrorTransactions#dropStaleTombstones}. */
    public long dropStaleTombstones(DocumentGrant grant, Instant cutoff, EventSteps attempt) {
        return transactions.dropStaleTombstones(grant, cutoff, attempt);
    }

    /**
     * Runs {@code write} — one whole {@code REQUIRES_NEW} transaction — retrying it exactly once in a new
     * transaction when a concurrent writer won the optimistic-lock race.
     */
    private <T> @Nullable T retryOnce(Supplier<T> write, String identifier) {
        try {
            return write.get();
        } catch (ObjectOptimisticLockingFailureException conflict) {
            log.debug("outline.sync: concurrent update racing {} — retrying once", identifier);
            return write.get();
        }
    }
}
