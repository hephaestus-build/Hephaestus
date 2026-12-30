package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Resource;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.platform.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.MirrorRead;
import de.tum.cit.aet.hephaestus.work.outline.OutlineProperties;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.outline.item.OutlineDocumentEventRecorder;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * Reconciles a workspace's ENABLED {@code outline_collection} rows into the {@code outline_document} mirror.
 * Three entry paths share one upsert core: {@link #syncWorkspace} (authoritative full reconcile),
 * {@link #syncPendingCollections} (only the collections that wait), and {@link #refreshDocument} / {@link #refreshCollectionCatalog} (webhook).
 *
 * <p><b>Nothing here is transactional.</b> Enumeration and export are blocking HTTP; holding a transaction
 * across them would pin a pooled connection and leave a Postgres backend {@code idle in transaction} for as
 * long as Outline is slow. Each write is its own short {@code REQUIRES_NEW} transaction via
 * {@link OutlineMirrorWriter}, so progress commits incrementally and a pass that dies mid-way keeps what it
 * already wrote.
 *
 * <p>The diff runs on {@link OutlineDocumentSnapshot}s, never entities — bodies are unbounded {@code text}
 * and the diff needs only timestamps, hashes and body presence. Only rows actually written are loaded whole.
 *
 * <p>This class only ever enumerates and upserts. Everything that <em>removes</em> mirrored content —
 * tombstoning, clearing a deleted collection, and the body-size eviction — lives in
 * {@link OutlineMirrorRetentionService}. This class decides <em>whether</em> a sweep may run, by the rules
 * below, and {@link OutlineDeletionSweep} asks Outline what a sweep may remove.
 *
 * <p><b>Invariants.</b> Tombstone-by-absence needs BOTH guards to hold. It runs only on a clean pass (full
 * enumeration, nothing skipped for budget), and Outline confirms each absence: losing visibility of a collection, a truncated enumeration
 * or a provider limit all skip the sweep
 * instead of deleting documents. And it runs only on a {@link SyncJobType#RECONCILIATION} pass — a mirror
 * still being populated by an {@code INITIAL} job has nothing stale in it, and every document not fetched
 * yet would read as an upstream deletion to a set difference. That is the same rule the SCM deletion sweeps
 * obey. Archived documents are never tombstoned — see {@link #syncArchivedDocuments}.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineDocumentSyncService {

    private static final Logger log = LoggerFactory.getLogger(OutlineDocumentSyncService.class);

    /** Archive is soft: it stamps {@code archivedAt} and never wipes body/hash/authors. */
    private static final String ARCHIVE_EVENT = "documents.archive";

    private static final String UPDATE_EVENT = "documents.update";

    private static final String UNPUBLISH_EVENT = "documents.unpublish";

    private static final int MAX_ERROR_LENGTH = 2048;

    /** Matches {@code outline_collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final Outline access;
    private final OutlineContent content;
    private final OutlineDeletionSweep deletionSweep;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineProperties properties;
    private final OutlineMirrorWriter mirrorWriter;
    private final OutlineMirrorRetentionService retention;
    /**
     * Record outside any transaction of ours: submission opens one of its own and locks the workspace inside it. A
     * failed offer never fails the sync, because the ledger row already written is what a later pass re-offers.
     */
    private final OutlineDocumentEventRecorder eventRecorder;

    private final OutlineReaderSync readerSync;

    /**
     * Full reconcile of the workspace's mirror against upstream Outline, for a delivery that names no document. A
     * no-op when the connection of the grant is not usable any more, or has no registered collections.
     *
     * @throws DeferredUntilException if Outline limits a read, so that the inbox waits and gives the delivery again. What
     *     this try stored stays in the mirror.
     */
    public void syncWorkspace(Access grant, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, Mode.DELIVERY).orElse(null);
        if (ctx == null) return;
        syncWorkspace(ctx, null, SyncJobType.RECONCILIATION, attempt);
    }

    /**
     * The full reconcile of a job: it waits for a short limit itself, and a longer one ends the run with a warning.
     * It reports per-collection progress and checks cooperative cancellation between collections through
     * {@code handle} — the port the unified sync-job runner threads its job handle through. {@code null} does neither.
     *
     * <p>{@code type} is forwarded rather than dropped: it is what decides whether a clean enumeration ends
     * by tombstoning that collection's vanished documents, and it is the only difference between an
     * {@code INITIAL} and a {@code RECONCILIATION} run here — every other step only ever upserts.
     */
    public void syncWorkspace(
            Access grant, @Nullable SyncExecutionHandle handle, SyncJobType type, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, Mode.JOB).orElse(null);
        if (ctx == null) {
            reportWarning(handle, SyncPhase.CONNECTION, "Connection context is unavailable.", null);
            return;
        }
        try {
            syncWorkspace(ctx, handle, type, attempt);
        } catch (DeferredUntilException e) {
            logRateLimited(grant.workspaceId(), e);
            reportWarning(
                    handle,
                    SyncPhase.COLLECTIONS,
                    "Collection synchronization stopped at the provider rate limit.",
                    null);
        }
    }

    private void syncWorkspace(
            SyncContext ctx, @Nullable SyncExecutionHandle handle, SyncJobType type, EventSteps attempt) {
        long workspaceId = ctx.workspaceId();
        Instant now = collectionRepository.databaseNow();
        BooleanSupplier cancelled = cancellationOf(handle);
        Map<String, Entry> live = refreshCatalog(ctx, now, attempt);
        deletionSweep.clearDeletedCollections(ctx.grant(), ctx.mode(), live.keySet(), attempt);
        List<OutlineCollection> collections =
                collectionRepository.findForSync(workspaceId, ctx.connectionId(), MirrorState.ENABLED);
        SyncPass pass = new SyncPass(properties.sync().exportBudget());
        Map<String, OutlineDocumentSnapshot> existing = loadExisting(ctx);
        int synced = syncCollections(handle, collections, cancelled, collection -> {
            if (!live.containsKey(collection.getCollectionId())) {
                // Outline did not say that it is deleted, and visibility loss ≠ deletion: never tombstone documents we
                // merely cannot see.
                recordCollectionError(
                        ctx, collection, "Collection is no longer visible to the Outline API key", attempt);
                reportWarning(
                        handle,
                        SyncPhase.COLLECTIONS,
                        "Collection is no longer visible to the Outline API key.",
                        collection.getName());
                return CollectionOutcome.INVISIBLE;
            }
            // The stalest come first, so what this job read before its server stopped is at the end.
            if (readInJob(handle, collection)) return CollectionOutcome.SYNCED;
            return syncOneCollectionRecordingError(ctx, collection, existing, pass, now, type, cancelled, attempt);
        });
        try {
            syncActivity(ctx, pass, cancelled);
        } finally {
            retention.enforceSizeCap(ctx.grant());
        }
        long stale = mirrorWriter.dropStaleTombstones(
                ctx.grant(), now.minus(properties.removedDocumentRetention()), attempt);
        log.info(
                "outline.sync: workspaceId={} collections={} synced={} budgetLeft={} staleDropped={}",
                workspaceId,
                collections.size(),
                synced,
                pass.remaining(),
                stale);
    }

    /**
     * Syncs only ENABLED collections still {@code PENDING} — the resume path after a budget-exhausted pass.
     * A fully caught-up workspace makes zero API calls.
     *
     * <p>Reports per-collection progress and checks cooperative cancellation between collections through {@code
     * handle} — the port the sync-job runner threads its job handle through. {@code null} does neither.
     */
    public void syncPendingCollections(Access grant, @Nullable SyncExecutionHandle handle) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant, Mode.JOB).orElse(null);
        if (ctx == null) {
            reportWarning(handle, SyncPhase.CONNECTION, "Connection context is unavailable.", null);
            return;
        }
        List<OutlineCollection> pending =
                collectionRepository
                        .findByWorkspaceIdAndStateAndSyncStatus(workspaceId, MirrorState.ENABLED, SyncStatus.PENDING)
                        .stream()
                        .filter(c -> c.getConnectionId() == ctx.connectionId())
                        .toList();
        if (pending.isEmpty()) {
            return;
        }
        Instant now = collectionRepository.databaseNow();
        BooleanSupplier cancelled = cancellationOf(handle);
        SyncPass pass = new SyncPass(properties.sync().exportBudget());
        Map<String, OutlineDocumentSnapshot> existing = loadExisting(ctx);
        try {
            // Each of these is a full enumeration of its collection, so a clean pass here may sweep.
            syncCollections(
                    handle,
                    pending,
                    cancelled,
                    collection -> syncOneCollectionRecordingError(
                            ctx,
                            collection,
                            existing,
                            pass,
                            now,
                            SyncJobType.RECONCILIATION,
                            cancelled,
                            EventSteps.untracked()));
            syncActivity(ctx, pass, cancelled);
        } catch (DeferredUntilException e) {
            logRateLimited(workspaceId, e);
            reportWarning(
                    handle,
                    SyncPhase.COLLECTIONS,
                    "Collection synchronization stopped at the provider rate limit.",
                    null);
        }
        // This pass exports bodies too, so it must also enforce the cap — including after a
        // rate-limited abort, since bodies exported before the pause still count against it.
        retention.enforceSizeCap(grant);
    }

    /**
     * Syncs {@code collections} one after the other. A collection that lost a document to a lock is tried again after
     * all others: the lock of a workspace or a connection is short, and Outline is asked again only for the listings,
     * for what was lost, and for the documents that no listing gives a time of change. A collection that loses again
     * stays PENDING for the next job of the waiting collections.
     *
     * @return how many collections were synced
     */
    private static int syncCollections(
            @Nullable SyncExecutionHandle handle,
            List<OutlineCollection> collections,
            BooleanSupplier cancelled,
            Function<OutlineCollection, CollectionOutcome> sync) {
        int synced = 0;
        int done = 0;
        List<OutlineCollection> locked = new ArrayList<>();
        for (int i = 0; i < collections.size() + locked.size() && !cancelled.getAsBoolean(); i++) {
            boolean again = i >= collections.size();
            OutlineCollection collection = again ? locked.get(i - collections.size()) : collections.get(i);
            CollectionOutcome outcome = sync.apply(collection);
            if (outcome == CollectionOutcome.LOCKED && !again) {
                locked.add(collection);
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
    private static boolean readInJob(@Nullable SyncExecutionHandle handle, OutlineCollection collection) {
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
    private static BooleanSupplier cancellationOf(@Nullable SyncExecutionHandle handle) {
        return handle == null ? () -> false : handle::isCancellationRequested;
    }

    /** Marks the enclosing job partially successful; no-op on the unhandled (webhook) path. */
    private static void reportWarning(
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

    /**
     * Webhook targeted refresh of one document. A dated {@link #ARCHIVE_EVENT} stamps {@code archivedAt} without an API
     * call. A deletion here proves none, so it reads the document first, and so does {@link #UNPUBLISH_EVENT}. Anything
     * else reads the document from Outline and upserts it if its collection is mirrored. A document that Outline
     * does not have or that is not published tombstones. If Outline refuses the document to the key, only
     * {@link #UNPUBLISH_EVENT} tombstones it, and any other read fails. A move can revoke a previously mirrored document even on a timestamp tie.
     */
    public void refreshDocument(
            Access grant, String eventName, String documentId, OutlineDocumentNotice notice, EventSteps attempt) {
        var ctx = resolveContext(grant, Mode.DELIVERY).orElse(null);
        if (ctx == null) return;
        refreshDocument(
                ctx,
                eventName,
                documentId,
                notice,
                UPDATE_EVENT.equals(eventName) && attempt.eventReceipt() != null,
                attempt);
    }

    private void refreshDocument(
            SyncContext ctx,
            String eventName,
            String documentId,
            OutlineDocumentNotice notice,
            boolean recordReconciledUpdate,
            EventSteps attempt) {
        long workspaceId = ctx.workspaceId();
        if (documentId == null || documentId.isBlank()) {
            return;
        }
        Optional<OutlineDocumentSnapshot> mirrored =
                documentRepository.findSnapshotByDocumentId(workspaceId, ctx.connectionId(), documentId);
        boolean archives = ARCHIVE_EVENT.equals(eventName);
        // OutlineMirrorRetentionService#applyDeletion takes each deletion that the delivery proves. One that
        // arrives here has no time, or does not show the document as deleted.
        boolean unpublishes = UNPUBLISH_EVENT.equals(eventName);
        boolean removes = Resource.deletesDocument(eventName) || unpublishes;
        if (mirrored.isEmpty() && (removes || archives)) return;
        // An undated lifecycle event cannot prove deletion or archival of the current document, and an unpublish event
        // does not say whether somebody published the document again.
        // Read the provider now instead of applying a replayed event name to newer state.
        if (removes || (archives && notice.updatedAt() == null)) {
            // A failed confirmation must reach the consumer retry before deletion can be applied. Outline shows
            // a draft to few people, so a refusal confirms an unpublish event. For any other event it proves nothing.
            var part = unpublishes ? Part.READABLE_DOCUMENT : Part.DOCUMENT;
            var current =
                    MirrorRead.document(ctx.read(part, documentId)).filter(OutlineDocumentSyncService::isPublished);
            if (current.isEmpty()) {
                mirrored.filter(d -> !d.isDeleted())
                        .ifPresent(d -> retention.tombstone(
                                ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt(), attempt));
                return;
            }
            if (current.get().updatedAt() == null) return;
            refreshDocument(
                    ctx,
                    current.get().archivedAt() == null ? UPDATE_EVENT : ARCHIVE_EVENT,
                    documentId,
                    new OutlineDocumentNotice(
                            current.get().collectionId(),
                            current.get().updatedAt(),
                            current.get().archivedAt()),
                    false,
                    attempt);
            return;
        }
        // Reject older payloads before resuming a committed step, but let a tied retry finish its event.
        Instant payloadUpdatedAt = notice.updatedAt();
        if (payloadUpdatedAt != null
                && mirrored.isPresent()
                && ProviderStateVersion.isOlder(payloadUpdatedAt, mirrored.get().outlineUpdatedAt())) {
            log.debug("Skipped stale Outline delivery: workspaceId={}, event={}", workspaceId, eventName);
            return;
        }
        // A mirror write can commit before its event transaction. Finish that event on redelivery.
        if (attempt.completed("outline.document.upsert." + ctx.connectionId() + "." + documentId)
                || attempt.completed("outline.document.update." + ctx.connectionId() + "." + documentId)) {
            mirrored.ifPresent(document -> {
                Instant archivedAt = document.archivedAt();
                Instant occurredAt = ARCHIVE_EVENT.equals(eventName) && archivedAt != null
                        ? archivedAt
                        : Objects.requireNonNullElseGet(attempt.eventReceipt(), Instant::now);
                eventRecorder.record(ctx.grant(), document, eventName, occurredAt, FoundBy.WEBHOOK, attempt);
            });
            return;
        }
        if (payloadUpdatedAt != null
                && mirrored.isPresent()
                && !"documents.move".equals(eventName)
                && mirrored.get().collectionId().equals(notice.collectionId())
                && ProviderStateVersion.cannotReplace(
                        payloadUpdatedAt, mirrored.get().outlineUpdatedAt())
                && (mirrored.get().hasBody() || archives)) {
            // Older versions have already returned. Reconciliation can store this version without its occasion.
            var document = mirrored.get();
            if (recordReconciledUpdate
                    && document.collectionId().equals(notice.collectionId())
                    && mirroredCollection(ctx, document.collectionId()).isPresent()) {
                eventRecorder.record(
                        ctx.grant(),
                        document,
                        eventName,
                        Objects.requireNonNullElseGet(attempt.eventReceipt(), Instant::now),
                        FoundBy.WEBHOOK,
                        attempt);
                return;
            }
            log.debug("Skipped stale Outline delivery: workspaceId={}, event={}", workspaceId, eventName);
            return;
        }
        if (archives) {
            Instant archivedAt = notice.archivedAt() != null ? notice.archivedAt() : Instant.now();
            if (payloadUpdatedAt == null) return;
            mirrored.filter(d -> !d.isDeleted()).ifPresent(d -> {
                var archived = mirrorWriter.updateDocument(
                        ctx.grant(),
                        documentId,
                        payloadUpdatedAt,
                        doc -> {
                            doc.withdrawListing();
                            doc.setArchivedAt(archivedAt);
                            doc.setOutlineRevision(null);
                            doc.setOutlineUpdatedAt(payloadUpdatedAt);
                        },
                        attempt);
                eventRecorder.record(ctx.grant(), archived, eventName, archivedAt, FoundBy.WEBHOOK, attempt);
            });
            return;
        }
        String noticedCollectionId = notice.collectionId();
        // Not ours to ingest: the document is in a collection that nobody selected, or, as a draft, in none.
        if (mirrored.isEmpty()
                && (noticedCollectionId == null
                        ? payloadUpdatedAt != null
                        : mirroredCollection(ctx, noticedCollectionId).isEmpty())) {
            return;
        }
        boolean moving = mirrored.isPresent()
                && ("documents.move".equals(eventName)
                        || (noticedCollectionId != null
                                && !mirrored.get().collectionId().equals(noticedCollectionId)));
        Document meta = MirrorRead.document(ctx.read(moving ? Part.READABLE_DOCUMENT : Part.DOCUMENT, documentId))
                .filter(OutlineDocumentSyncService::isPublished)
                .orElse(null);
        if (meta == null) {
            mirrored.filter(d -> !d.isDeleted())
                    .ifPresent(d -> retention.tombstone(
                            ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt(), attempt));
            return;
        }
        if (!documentId.equals(meta.id())) return;
        Optional<OutlineCollection> collection =
                Optional.ofNullable(meta.collectionId()).flatMap(id -> mirroredCollection(ctx, id));
        if (collection.isEmpty()) {
            mirrored.filter(d -> !d.isDeleted() && !d.collectionId().equals(meta.collectionId()))
                    .ifPresent(d -> retention.tombstone(
                            ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt(), attempt));
            return;
        }
        Map<String, OutlineDocumentSnapshot> existing = new HashMap<>();
        mirrored.ifPresent(d -> existing.put(documentId, d));
        Instant now = Instant.now();
        if (upsert(ctx, collection.get(), null, meta, existing, /* budget: single doc */ null, now, attempt)
                == UpsertOutcome.INCOMPLETE) return;
        if (!access.accepts(ctx.grant(), Outline.Check.CURRENT)) return;
        // Read the row back rather than recording from `mirrored`: a content version is keyed on
        // the document's hash, and this event records a content change.
        documentRepository
                .findSnapshotByDocumentId(workspaceId, ctx.connectionId(), documentId)
                .ifPresent(refreshed -> eventRecorder.record(
                        ctx.grant(),
                        refreshed,
                        eventName,
                        Objects.requireNonNullElseGet(attempt.eventReceipt(), () -> now),
                        FoundBy.WEBHOOK,
                        attempt));
    }

    private static boolean isPublished(Document document) {
        return document.deletedAt() == null && document.publishedAt() != null;
    }

    private Optional<OutlineCollection> mirroredCollection(SyncContext ctx, String collectionId) {
        return collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(ctx.workspaceId(), ctx.connectionId(), collectionId)
                .filter(OutlineCollection::isEnabled);
    }

    /**
     * Webhook collection-event refresh: one {@code collections.list} refreshes the catalog fields of the mirrored rows.
     * {@link OutlineMirrorRetentionService#applyDeletion} takes the deletion of a collection.
     */
    public void refreshCollectionCatalog(Access grant, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, Mode.DELIVERY).orElse(null);
        if (ctx == null) {
            return;
        }
        // A collection event can close access. A failed read must reach the inbox for another attempt.
        refreshCatalog(ctx, collectionRepository.databaseNow(), attempt);
    }

    private Map<String, Entry> refreshCatalog(SyncContext ctx, Instant requestedAt, EventSteps attempt) {
        var selections = mirroredCollections(ctx).stream()
                .map(OutlineCollection::selection)
                .toList();
        Map<String, Entry> live = new LinkedHashMap<>();
        for (Entry collection : ctx.catalog()) {
            if (collection.id() != null) {
                live.put(collection.id(), collection);
            }
        }
        for (var selection : selections) {
            Entry upstream = live.get(selection.collectionId());
            // A retry reads the catalog again. A new withdrawal must not reuse a committed confirmation's step.
            mirrorWriter.updateCollection(
                    ctx.grant(),
                    selection.collectionId(),
                    OutlineMirrorWriter.CATALOG + selection.registrationId() + "." + selection.generation(),
                    target -> {
                        if (target.getId() != selection.registrationId()) return;
                        target.recordTeamAccess(selection, requestedAt, OutlineSyncMapping.teamPermission(upstream));
                        if (upstream == null) return;
                        target.setName(upstream.name());
                        target.setUrlId(upstream.urlId());
                        target.setColor(upstream.color());
                        target.setIcon(upstream.icon());
                        target.setDescription(
                                OutlineSyncMapping.truncate(upstream.description(), MAX_DESCRIPTION_LENGTH));
                    },
                    attempt);
        }
        return live;
    }

    /**
     * Syncs one collection, recording a per-collection API failure as {@code lastSyncError} so the remaining
     * collections still run. Rate limits propagate and abort the whole pass.
     */
    private CollectionOutcome syncOneCollectionRecordingError(
            SyncContext ctx,
            OutlineCollection collection,
            Map<String, OutlineDocumentSnapshot> existing,
            SyncPass pass,
            Instant now,
            SyncJobType type,
            BooleanSupplier cancelled,
            EventSteps attempt) {
        try {
            return syncOneCollection(ctx, collection, existing, pass, now, type, cancelled, attempt)
                    ? CollectionOutcome.SYNCED
                    : CollectionOutcome.FAILED;
        } catch (ObjectOptimisticLockingFailureException e) {
            abortIncomplete(ctx, collection.getCollectionId(), attempt);
            return CollectionOutcome.LOCKED;
        } catch (MirrorRead.Failure e) {
            String message = e.getMessage() == null ? "Outline API call failed" : e.getMessage();
            // A real gap in the mirror — log for ops in addition to the lastSyncError the admin surface reads.
            // The admin surface reads the message from lastSyncError; the shared log keeps the failure class.
            log.warn(
                    "outline.sync: collection sync failed for workspaceId={}, collectionId={}: {}",
                    ctx.workspaceId(),
                    collection.getCollectionId(),
                    e.getClass().getSimpleName());
            recordCollectionError(ctx, collection, message, attempt);
            return CollectionOutcome.FAILED;
        }
    }

    /**
     * Enumerate + upsert one collection under the shared export budget. A CLEAN pass (full enumeration,
     * no skipped export or failed write) marks the row COMPLETE. A reconciliation then sweeps the rows
     * that this pass found in no collection. A budget-exhausted collection stays PENDING.
     *
     * <p>{@code cancelled} is polled per document, not just per collection. A single collection may hold
     * hundreds of documents and each export is its own round trip, so a cancel checked only between
     * collections could leave a job hammering Outline for the whole export budget after the admin asked it
     * to stop. A cancelled pass takes the same exit as a budget-exhausted one: leave the row PENDING and
     * write nothing derived from the partial enumeration — in particular never the COMPLETE stamp and never
     * the tombstone sweep, whose {@code seen} set is the one thing an aborted enumeration renders unsafe.
     */
    private boolean syncOneCollection(
            SyncContext ctx,
            OutlineCollection collection,
            Map<String, OutlineDocumentSnapshot> existing,
            SyncPass pass,
            Instant now,
            SyncJobType type,
            BooleanSupplier cancelled,
            EventSteps attempt) {
        String collectionId = collection.getCollectionId();
        // documents.list is newest-first, so the budget is spent on the most recently edited documents.
        List<Document> metas = MirrorRead.documents(ctx.read(Part.DOCUMENTS, collectionId));
        Map<String, OutlineSyncMapping.FlatNode> nodeById = new LinkedHashMap<>();
        List<OutlineSyncMapping.FlatNode> flat = new ArrayList<>();
        OutlineSyncMapping.flatten(MirrorRead.tree(ctx.read(Part.TREE, collectionId)), null, flat);
        for (OutlineSyncMapping.FlatNode node : flat) {
            nodeById.put(node.id(), node);
        }
        // Before the first write, so that a collection that stops early still protects these. Archived documents follow
        // with their own listing.
        metas.stream().map(Document::id).filter(Objects::nonNull).forEach(pass.listed::add);
        pass.listed.addAll(nodeById.keySet());

        Set<String> seen = new HashSet<>();
        int skippedForBudget = 0;
        for (Document meta : metas) {
            if (cancelled.getAsBoolean()) {
                abortIncomplete(ctx, collectionId, attempt);
                return true;
            }
            if (meta.id() == null) {
                continue;
            }
            seen.add(meta.id());
            UpsertOutcome outcome =
                    upsert(ctx, collection, nodeById.get(meta.id()), meta, existing, pass, now, attempt);
            if (outcome == UpsertOutcome.INCOMPLETE) {
                abortIncomplete(ctx, collectionId, attempt);
                return false;
            }
            if (outcome == UpsertOutcome.SKIPPED_FOR_BUDGET) {
                skippedForBudget++;
            }
        }
        // Tree-only nodes (present in the structure but absent from documents.list) still count as seen
        // so a clean pass does not tombstone them.
        for (OutlineSyncMapping.FlatNode node : flat) {
            if (cancelled.getAsBoolean()) {
                abortIncomplete(ctx, collectionId, attempt);
                return true;
            }
            if (!seen.add(node.id())) {
                continue;
            }
            UpsertOutcome outcome = upsert(ctx, collection, node, null, existing, pass, now, attempt);
            if (outcome == UpsertOutcome.INCOMPLETE) {
                abortIncomplete(ctx, collectionId, attempt);
                return false;
            }
            if (outcome == UpsertOutcome.SKIPPED_FOR_BUDGET) {
                skippedForBudget++;
            }
        }

        var archivedRows = MirrorRead.documents(ctx.read(Part.ARCHIVE, collectionId));
        OptionalInt archived =
                syncArchivedDocuments(ctx, collection, archivedRows, existing, seen, pass, now, cancelled, attempt);
        if (archived.isEmpty()) {
            abortIncomplete(ctx, collectionId, attempt);
            return false;
        }
        skippedForBudget += archived.getAsInt();
        if (cancelled.getAsBoolean()) {
            // The archived pass may have stopped part-way, so `seen` is short by an unknown number of
            // archived documents — exactly the rows the sweep must never touch.
            abortIncomplete(ctx, collectionId, attempt);
            return true;
        }

        // Coverage counters are written on EVERY full enumeration (clean or budget-exhausted): the seen
        // set is complete either way — only exports were skipped, never the enumeration itself.
        int documentsUpstream = seen.size();
        int skipped = skippedForBudget;
        if (skipped > 0) {
            mirrorWriter.updateCollection(
                    ctx.grant(),
                    collectionId,
                    "progress",
                    target -> {
                        target.setDocumentsUpstream(documentsUpstream);
                        target.setExportsSkippedForBudget(skipped);
                        target.setSyncStatus(SyncStatus.PENDING);
                        target.setLastSyncError(null);
                    },
                    attempt);
            return true;
        }
        // Tombstone-by-absence — RECONCILIATION only, the same rule the SCM deletion sweeps obey, and the
        // one thing that makes RECONCILIATION different from INITIAL here. Everything above only upserts,
        // so an INITIAL run still populates the mirror fully; it just never infers a deletion from a mirror
        // it is only half-way through building. The budget-exhausted return above is the other, independent
        // guard: an incomplete enumeration deletes nothing regardless of job type.
        // A document that another collection already listed has moved, not vanished. When that collection stopped
        // before it wrote the move, the mirrored row still names this one.
        if (type == SyncJobType.RECONCILIATION
                && !deletionSweep.tombstoneVanished(
                        ctx.grant(), ctx.mode(), collectionId, existing, pass.listed, now, cancelled, attempt)) {
            abortIncomplete(ctx, collectionId, attempt);
            return true;
        }
        mirrorWriter.updateCollection(
                ctx.grant(),
                collectionId,
                "progress",
                target -> {
                    target.setDocumentsUpstream(documentsUpstream);
                    target.setExportsSkippedForBudget(skipped);
                    target.setDocumentsSyncedAt(now);
                    target.setSyncStatus(SyncStatus.COMPLETE);
                    target.setLastSyncError(null);
                },
                attempt);
        if (collection.getReaders().getReadersSyncedAt() != null) {
            if (!pass.checkedReader) {
                pass.reader = content.reader(ctx.grant(), ctx.mode());
                pass.checkedReader = true;
            }
            if (pass.reader.isPresent()) {
                var subject = pass.reader.get();
                var listed = Stream.concat(metas.stream(), archivedRows.stream())
                        .filter(meta -> meta.id() != null
                                && isPublished(meta)
                                && collectionId.equals(meta.collectionId())
                                && observedRevision(meta) != null)
                        .map(meta -> {
                            var observed = existing.get(meta.id());
                            return observed != null
                                            && Objects.equals(observed.outlineRevision(), observedRevision(meta))
                                            && Objects.equals(observed.outlineUpdatedAt(), meta.updatedAt())
                                    ? observed
                                    : null;
                        })
                        .filter(Objects::nonNull)
                        .toList();
                var selection = collection.selection();
                var stamped = readerSync.confirm(ctx.grant(), selection, subject, listed);
                for (var doc : listed) {
                    if (doc.hasBody() && stamped.contains(doc.id()))
                        pass.activity.put(doc.id(), new Listed(selection, doc));
                }
            }
        }
        // The sweep and the line above write nothing for a grant that ended, so the run must not report success.
        return access.accepts(ctx.grant(), Outline.Check.CURRENT);
    }

    /**
     * The exit an aborted enumeration takes: mark the collection PENDING and write nothing else.
     *
     * <p>Deliberately writes no coverage counters and no {@code documentsSyncedAt} — both describe a complete
     * enumeration, and this one is not. PENDING is what makes a later job pick the collection back up,
     * so a cancelled job leaves the mirror converging rather than frozen mid-collection.
     */
    private void abortIncomplete(SyncContext ctx, String collectionId, EventSteps attempt) {
        log.info(
                "outline.sync: collection sync incomplete for workspaceId={}, collectionId={} — left PENDING",
                ctx.workspaceId(),
                collectionId);
        mirrorWriter.updateCollection(
                ctx.grant(), collectionId, "incomplete", target -> target.setSyncStatus(SyncStatus.PENDING), attempt);
    }

    /**
     * Upserts one document. An unchanged document (body current and every denormalized field already equal to
     * what this pass would write) touches no row at all, so a stable wiki does zero writes per reconcile; a
     * current body with shifted metadata rewrites without re-exporting. With the budget exhausted the document
     * is left entirely untouched — a partially-written row would masquerade as an eviction placeholder.
     *
     * <p>The export happens before the write transaction opens, so the body crosses the wire with no JDBC
     * connection held.
     */
    private UpsertOutcome upsert(
            SyncContext ctx,
            OutlineCollection collection,
            OutlineSyncMapping.@Nullable FlatNode node,
            @Nullable Document meta,
            Map<String, OutlineDocumentSnapshot> existing,
            @Nullable SyncPass pass,
            Instant now,
            EventSteps attempt) {
        String documentId = node != null ? node.id() : (meta == null ? null : meta.id());
        if (documentId == null) {
            return UpsertOutcome.UNCHANGED;
        }
        Instant upstreamUpdatedAt = meta == null ? null : meta.updatedAt();
        OutlineDocumentSnapshot existingRow = existing.get(documentId);
        if (existingRow != null && ProviderStateVersion.isOlder(upstreamUpdatedAt, existingRow.outlineUpdatedAt())) {
            return UpsertOutcome.UNCHANGED;
        }

        // Computed once so the skip decision compares against exactly what the mutator would write.
        String desiredCollectionId = collection.getCollectionId();
        String desiredCollectionSlug = OutlineSyncMapping.collectionSlug(collection);
        String desiredParentDocumentId = node != null && node.parentId() != null
                ? node.parentId()
                : (meta == null ? null : meta.parentDocumentId());
        String desiredTitle =
                node != null && node.title() != null ? node.title() : (meta == null ? null : meta.title());
        String desiredSlug = OutlineSyncMapping.resolveSlug(node, meta);
        Instant desiredArchivedAt = meta == null ? null : meta.archivedAt();

        boolean bodyUnchanged = existingRow != null
                && !existingRow.isDeleted()
                && existingRow.contentHash() != null
                && existingRow.outlineUpdatedAt() != null
                && upstreamUpdatedAt != null
                && existingRow.outlineUpdatedAt().equals(upstreamUpdatedAt)
                && (meta == null || Objects.equals(existingRow.outlineRevision(), observedRevision(meta)));

        // Nothing to persist: skip the write transaction and the full-entity load it would incur.
        if (bodyUnchanged
                && existingRow != null
                && Objects.equals(existingRow.collectionId(), desiredCollectionId)
                && Objects.equals(existingRow.collectionSlug(), desiredCollectionSlug)
                && Objects.equals(existingRow.parentDocumentId(), desiredParentDocumentId)
                && Objects.equals(existingRow.title(), desiredTitle)
                && Objects.equals(existingRow.slug(), desiredSlug)
                && Objects.equals(existingRow.archivedAt(), desiredArchivedAt)) {
            return UpsertOutcome.UNCHANGED;
        }

        // A body write needs the document's authorship, which the write admits. A tree-only node comes without
        // it. The listing and a webhook payload carry it, collaborators included.
        Document authored = bodyUnchanged || meta != null
                ? meta
                : MirrorRead.document(ctx.read(Part.DOCUMENT, documentId)).orElse(null);
        if (authored == null
                || !documentId.equals(authored.id())
                || !isPublished(authored)
                || !desiredCollectionId.equals(authored.collectionId())) return UpsertOutcome.INCOMPLETE;
        if (!bodyUnchanged && pass != null && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }

        String body = bodyUnchanged ? null : markdown(ctx, authored, documentId);
        String contentHash = body == null ? null : OutlineSyncMapping.sha256Hex(body);

        OutlineDocumentSnapshot written = mirrorWriter.upsertDocument(
                ctx.grant(),
                documentId,
                upstreamUpdatedAt,
                doc -> {
                    // Somebody unpublished or deleted the document after this pass read the mirror.
                    if (existingRow != null && !existingRow.isDeleted() && doc.isDeleted()) return;
                    if (existingRow != null
                            && ProviderStateVersion.cannotReplace(upstreamUpdatedAt, doc.getOutlineUpdatedAt())
                            && !Objects.equals(existingRow.version(), doc.getVersion())) return;
                    doc.withdrawListing();
                    doc.setCollectionId(desiredCollectionId);
                    doc.setCollectionSlug(desiredCollectionSlug);
                    doc.setParentDocumentId(desiredParentDocumentId);
                    doc.setTitle(desiredTitle);
                    doc.setSlug(desiredSlug);
                    // Listings exclude archived documents; a tree-only node leaves the archive stamp untouched.
                    if (meta != null) doc.setArchivedAt(desiredArchivedAt);
                    if (bodyUnchanged) {
                        // Metadata shifted (renamed/moved) but the body is current — do not re-export.
                        return;
                    }
                    doc.setBodyMarkdown(body);
                    doc.setContentHash(contentHash);
                    doc.setBodyEvictedAt(null); // the body is back in the mirror — the eviction marker must not linger
                    doc.setOutlineUpdatedAt(upstreamUpdatedAt);
                    doc.setOutlineRevision(observedRevision(authored));
                    doc.setPublishedAt(authored.publishedAt());
                    OutlineSyncMapping.applyAuthorship(doc, authored);
                    doc.setDeletedAt(null); // revive a previously tombstoned document that reappeared upstream
                    doc.setLastMaterializedAt(now);
                },
                attempt);
        if (written == null) return UpsertOutcome.INCOMPLETE;
        existing.put(documentId, written);
        return bodyUnchanged ? UpsertOutcome.UNCHANGED : UpsertOutcome.EXPORTED;
    }

    // A separate export can race an edit. It is never proof of a numbered revision.
    private static @Nullable Long observedRevision(Document meta) {
        return meta.text() == null ? null : meta.number();
    }

    private static @Nullable String markdown(SyncContext ctx, Document meta, String id) {
        return meta.text() != null ? meta.text() : MirrorRead.text(ctx.read(Part.MARKDOWN, id));
    }

    /**
     * Enumerates a collection's archived documents (Outline's default listing excludes them) and adds each to
     * {@code seen}, so the tombstone-by-absence sweep never touches them — archive is recoverable, not a delete.
     *
     * <p>Stops early when {@code cancelled} trips — each archived document may cost its own export, so this
     * loop is as interruptible as the live one. The caller detects the short {@code seen} set and suppresses
     * the sweep.
     *
     * @return exports skipped for budget among the archived documents, or empty if a write failed
     */
    private OptionalInt syncArchivedDocuments(
            SyncContext ctx,
            OutlineCollection collection,
            List<Document> archived,
            Map<String, OutlineDocumentSnapshot> existing,
            Set<String> seen,
            SyncPass pass,
            Instant now,
            BooleanSupplier cancelled,
            EventSteps attempt) {
        int skipped = 0;
        archived.stream().map(Document::id).filter(Objects::nonNull).forEach(pass.listed::add);
        for (Document meta : archived) {
            if (cancelled.getAsBoolean()) {
                return OptionalInt.of(skipped);
            }
            if (meta.id() == null) {
                continue;
            }
            seen.add(meta.id());
            UpsertOutcome outcome = upsertArchived(ctx, collection, meta, existing, pass, now, attempt);
            if (outcome == UpsertOutcome.INCOMPLETE) return OptionalInt.empty();
            if (outcome == UpsertOutcome.SKIPPED_FOR_BUDGET) {
                skipped++;
            }
        }
        return OptionalInt.of(skipped);
    }

    /**
     * Upsert one archived document. Never re-exports a body just because {@code updatedAt} moved — an
     * archived document is not being edited, so that would waste the shared budget for no behavioral gain
     * — the ONE exception being a row that carries no body at all (never captured, or evicted), which
     * exports once to backfill it.
     */
    private UpsertOutcome upsertArchived(
            SyncContext ctx,
            OutlineCollection collection,
            Document meta,
            Map<String, OutlineDocumentSnapshot> existing,
            SyncPass pass,
            Instant now,
            EventSteps attempt) {
        String documentId = Objects.requireNonNull(meta.id(), "Outline document must have an id");
        OutlineDocumentSnapshot snapshot = existing.get(documentId);
        if (!isPublished(meta) || !collection.getCollectionId().equals(meta.collectionId()))
            return UpsertOutcome.INCOMPLETE;
        boolean needsExport = snapshot == null
                || snapshot.isDeleted()
                || !snapshot.hasBody()
                || !Objects.equals(snapshot.outlineRevision(), observedRevision(meta));
        if (needsExport && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }
        String body = needsExport ? markdown(ctx, meta, documentId) : null;
        String contentHash = body == null ? null : OutlineSyncMapping.sha256Hex(body);

        OutlineDocumentSnapshot written = mirrorWriter.upsertDocument(
                ctx.grant(),
                documentId,
                meta.updatedAt(),
                doc -> {
                    // Somebody unpublished or deleted the document after this pass read the mirror.
                    if (snapshot != null && !snapshot.isDeleted() && doc.isDeleted()) return;
                    if (snapshot != null
                            && ProviderStateVersion.cannotReplace(meta.updatedAt(), doc.getOutlineUpdatedAt())
                            && !Objects.equals(snapshot.version(), doc.getVersion())) return;
                    doc.setOutlineUpdatedAt(meta.updatedAt());
                    doc.withdrawListing();
                    doc.setCollectionId(collection.getCollectionId());
                    doc.setCollectionSlug(OutlineSyncMapping.collectionSlug(collection));
                    doc.setParentDocumentId(meta.parentDocumentId());
                    doc.setTitle(meta.title());
                    doc.setSlug(OutlineSyncMapping.resolveSlug(null, meta));
                    doc.setArchivedAt(meta.archivedAt() != null ? meta.archivedAt() : now);
                    doc.setDeletedAt(null);
                    if (!needsExport) return;
                    doc.setBodyMarkdown(body);
                    doc.setContentHash(contentHash);
                    doc.setBodyEvictedAt(null);
                    doc.setOutlineUpdatedAt(meta.updatedAt());
                    doc.setOutlineRevision(observedRevision(meta));
                    doc.setPublishedAt(meta.publishedAt());
                    OutlineSyncMapping.applyAuthorship(doc, meta);
                    doc.setLastMaterializedAt(now);
                },
                attempt);
        if (written == null) return UpsertOutcome.INCOMPLETE;
        existing.put(documentId, written);
        return needsExport ? UpsertOutcome.EXPORTED : UpsertOutcome.UNCHANGED;
    }

    private Optional<SyncContext> resolveContext(Access grant, Mode mode) {
        if (access.accepts(grant, Outline.Check.READABLE_KEY))
            return Optional.of(new SyncContext(content, grant, mode));
        log.warn(
                "outline.sync: no matching active connection with a usable key for workspaceId={}",
                grant.workspaceId());
        return Optional.empty();
    }

    /**
     * The mirror rows the reconcile diffs against, keyed by document id (spans all collections). Bodies
     * are deliberately NOT loaded — see {@link OutlineDocumentSnapshot}.
     */
    private Map<String, OutlineDocumentSnapshot> loadExisting(SyncContext ctx) {
        Map<String, OutlineDocumentSnapshot> existing = new HashMap<>();
        for (OutlineDocumentSnapshot doc :
                documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(ctx.workspaceId(), ctx.connectionId())) {
            existing.put(doc.documentId(), doc);
        }
        return existing;
    }

    /** Mirrored collection rows for this install (all states — catalog fields refresh on PAUSED too). */
    private List<OutlineCollection> mirroredCollections(SyncContext ctx) {
        return collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(ctx.workspaceId()).stream()
                .filter(c -> c.getConnectionId() == ctx.connectionId())
                .toList();
    }

    /** Record a per-collection failure on the admin-facing {@code lastSyncError}, clamped to the column width. */
    private void recordCollectionError(
            SyncContext ctx, OutlineCollection collection, String message, EventSteps attempt) {
        String clamped = OutlineSyncMapping.truncate(message, MAX_ERROR_LENGTH);
        mirrorWriter.updateCollection(
                ctx.grant(),
                collection.getCollectionId(),
                "error",
                target -> target.setLastSyncError(clamped),
                attempt);
    }

    private static void logRateLimited(long workspaceId, DeferredUntilException e) {
        // Pause, don't abort: progress committed so far is kept and the remainder resumes next tick. The
        // tombstone pass is intentionally skipped so a document we did not reach is never dropped.
        log.warn(
                "outline.sync: rate-limited for workspaceId={} — pausing this pass (until={})", workspaceId, e.until());
    }

    /** All reads of this pass use the same grant and the same limit policy. */
    private record SyncContext(OutlineContent content, Access grant, Mode mode) {
        List<Entry> catalog() {
            return MirrorRead.catalog(content.catalog(grant, mode));
        }

        OutlineContent.Content read(Part part, String id) {
            return content.text(grant, part, id, mode);
        }

        long workspaceId() {
            return grant.workspaceId();
        }

        long connectionId() {
            return grant.connectionId();
        }
    }

    private enum CollectionOutcome {
        SYNCED,
        FAILED,
        /** A document lost its write to a lock twice, and a later try in the same pass can store it. */
        LOCKED,
        /** Not readable with this key, and reported as that. */
        INVISIBLE,
    }

    private enum UpsertOutcome {
        EXPORTED,
        UNCHANGED,
        SKIPPED_FOR_BUDGET,
        INCOMPLETE,
    }

    private record Listed(OutlineCollection.Selection selection, OutlineDocumentSnapshot document) {}

    /** A rotation over the whole connection keeps a large first collection from taking every call. */
    private void syncActivity(SyncContext ctx, SyncPass pass, BooleanSupplier cancelled) {
        if (pass.activity.isEmpty() || pass.reader.isEmpty()) return;
        var listed = List.copyOf(pass.activity.values());
        int limit = 16;
        int offset = Math.floorMod((listed.getFirst().selection().generation() - 1) * limit, listed.size());
        for (int i = 0; i < Math.min(limit, listed.size()) && !cancelled.getAsBoolean(); i++) {
            var next = listed.get((offset + i) % listed.size());
            var doc = next.document();
            var comments = content.comments(ctx.grant(), doc.documentId(), ctx.mode());
            var revisions = content.revisions(ctx.grant(), doc.documentId(), ctx.mode());
            readerSync.activity(ctx.grant(), next.selection(), pass.reader.get(), doc, comments, revisions);
        }
    }

    /** Export allowance, and the documents listed so far, across this pass's collections. */
    private static final class SyncPass {

        private final Set<String> listed = new HashSet<>();
        // Limit independent comment and revision calls even on an unchanged, very large collection.
        private final Map<Long, Listed> activity = new TreeMap<>();
        private boolean checkedReader;
        private Optional<String> reader = Optional.empty();
        private int remaining;

        SyncPass(int budget) {
            this.remaining = budget;
        }

        boolean tryConsume() {
            if (remaining <= 0) {
                return false;
            }
            remaining--;
            return true;
        }

        int remaining() {
            return remaining;
        }
    }
}
