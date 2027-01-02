package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

final class OutlineCollectionSync {
    private OutlineCollectionSync() {}

    enum CollectionOutcome {
        SYNCED,
        DEFERRED,
        FAILED,
        /** A document lost its write to a lock twice, and a later try in the same pass can store it. */
        LOCKED,
        /** Not readable with this key, and reported as that. */
        INVISIBLE,
    }

    /**
     * Syncs {@code collections} one after the other. A collection that lost a document to a lock is tried again after
     * all others: the lock of a workspace or a connection is short, and Outline is asked again only for the listings,
     * for what was lost, and for the documents that no listing gives a time of change. A collection that loses again
     * stays PENDING for the next job of the waiting collections.
     *
     * @return how many collections were synced
     */
    static int syncCollections(
            @Nullable SyncExecutionHandle handle,
            List<OutlineCollection> collections,
            BooleanSupplier cancelled,
            Function<OutlineCollection, CollectionOutcome> sync) {
        int synced = 0;
        int done = 0;
        var work = new ArrayDeque<>(collections);
        var deferred = new ArrayDeque<OutlineCollection>();
        var retried = new HashSet<String>();
        while ((!work.isEmpty() || !deferred.isEmpty()) && !cancelled.getAsBoolean()) {
            // Even a retry after lock contention may report a move.
            var collection = (work.isEmpty() ? deferred : work).removeFirst();
            CollectionOutcome outcome = sync.apply(collection);
            if (outcome == CollectionOutcome.DEFERRED) {
                deferred.addLast(collection);
                continue;
            }
            if (outcome == CollectionOutcome.LOCKED && retried.add(collection.getCollectionId())) {
                work.addLast(collection);
                continue;
            }
            if (outcome == CollectionOutcome.SYNCED) {
                synced++;
            } else if (outcome != CollectionOutcome.INVISIBLE) {
                reportWarning(
                        handle,
                        SyncPhase.COLLECTIONS,
                        "Collection synchronization did not complete.",
                        collection.getName());
            }
            done++;
            reportCollectionDone(handle, done, collections.size(), collection.getName());
        }
        return synced;
    }

    /** Both times are of the database, so the clock of a server cannot hide a change that Outline had since. */
    static boolean readInJob(@Nullable SyncExecutionHandle handle, OutlineCollection collection) {
        Instant startedAt = handle == null ? null : handle.startedAt();
        Instant syncedAt = collection.getDocumentsSyncedAt();
        return startedAt != null
                && syncedAt != null
                && syncedAt.isAfter(startedAt)
                && collection.getSyncStatus() == SyncStatus.COMPLETE;
    }

    /**
     * The cooperative-cancellation port for the document-level loops, derived from the enclosing job's
     * handle. The unhandled (webhook) path gets a supplier that never trips.
     */
    static BooleanSupplier cancellationOf(@Nullable SyncExecutionHandle handle) {
        return handle == null ? () -> false : handle::isCancellationRequested;
    }

    /** Marks the enclosing job partially successful; no-op on the unhandled (webhook) path. */
    static void reportWarning(
            @Nullable SyncExecutionHandle handle, SyncPhase phase, String step, @Nullable String resource) {
        if (handle != null) {
            handle.reportWarnings(SyncProgress.ofResource(phase, step, resource, null, null));
        }
    }

    /** Reports one collection's finished sync attempt (success or recorded error) to the enclosing job. */
    private static void reportCollectionDone(
            @Nullable SyncExecutionHandle handle, int done, int total, @Nullable String collectionName) {
        if (handle != null) {
            handle.progress(
                    done,
                    total,
                    // Just the collection — "N of M" is already the progress bar's own reading
                    // (unitsCompleted/unitsTotal travel on the same record).
                    SyncProgress.ofResource(
                            SyncPhase.COLLECTIONS,
                            collectionName == null ? "Syncing collection" : "Syncing " + collectionName,
                            collectionName,
                            done,
                            total));
        }
    }
}
