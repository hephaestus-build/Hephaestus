package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletionCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.OutlineProperties;
import de.tum.cit.aet.hephaestus.work.outline.collection.OutlineCollectionAccess;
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
import java.util.function.BooleanSupplier;
import java.util.function.Function;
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
 * ({@link OutlineApiClient} throws rather than returning a short list), and an HTTP 429 all skip the sweep
 * instead of deleting documents. And it runs only on a {@link SyncJobType#RECONCILIATION} pass — a mirror
 * still being populated by an {@code INITIAL} job has nothing stale in it, and every document not fetched
 * yet would read as an upstream deletion to a set difference. That is the same rule the SCM deletion sweeps
 * obey. Archived documents are never tombstoned — see {@link #syncArchivedDocuments}.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineDocumentSyncService {

    private static final Logger log = LoggerFactory.getLogger(OutlineDocumentSyncService.class);

    /** Archive is soft: it stamps {@code archivedAt} and never wipes body/hash/authors. */
    private static final String ARCHIVE_EVENT = "documents.archive";

    private static final String UPDATE_EVENT = "documents.update";

    private static final String UNPUBLISH_EVENT = "documents.unpublish";

    private static final int MAX_ERROR_LENGTH = 2048;

    /** Matches {@code outline_collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final DocumentRequests access;
    private final OutlineContentClient outlineApiClient;
    private final OutlineDeletionCheck deletionCheck;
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

    public OutlineDocumentSyncService(
            DocumentRequests access,
            OutlineContentClient outlineApiClient,
            OutlineDeletionCheck deletionCheck,
            OutlineDeletionSweep deletionSweep,
            OutlineDocumentRepository documentRepository,
            OutlineCollectionRepository collectionRepository,
            OutlineProperties properties,
            OutlineMirrorWriter mirrorWriter,
            OutlineMirrorRetentionService retention,
            OutlineDocumentEventRecorder eventRecorder) {
        this.access = access;
        this.outlineApiClient = outlineApiClient;
        this.deletionCheck = deletionCheck;
        this.deletionSweep = deletionSweep;
        this.documentRepository = documentRepository;
        this.collectionRepository = collectionRepository;
        this.properties = properties;
        this.mirrorWriter = mirrorWriter;
        this.retention = retention;
        this.eventRecorder = eventRecorder;
    }

    /**
     * Full reconcile of the workspace's mirror against upstream Outline, for a delivery that names no document. A
     * no-op when the connection of the grant is not usable any more, or has no registered collections.
     *
     * @throws ThrottleException if Outline limits a read, so that the inbox waits and gives the delivery again. What
     *     this try stored stays in the mirror.
     */
    public void syncWorkspace(DocumentGrant grant, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, LimitWaits.DELIVERY).orElse(null);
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
            DocumentGrant grant, @Nullable SyncExecutionHandle handle, SyncJobType type, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, LimitWaits.JOB).orElse(null);
        if (ctx == null) {
            reportWarning(handle, SyncPhase.CONNECTION, "Connection context is unavailable.", null);
            return;
        }
        try {
            syncWorkspace(ctx, handle, type, attempt);
        } catch (ThrottleException e) {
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
        Map<String, OutlineCollectionModel> live = refreshCatalog(ctx, attempt);
        deletionSweep.clearDeletedCollections(ctx.grant(), ctx.limitWaits(), live.keySet(), attempt);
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
        retention.enforceSizeCap(ctx.grant());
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
    public void syncPendingCollections(DocumentGrant grant, @Nullable SyncExecutionHandle handle) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant, LimitWaits.JOB).orElse(null);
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
        } catch (ThrottleException e) {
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
     * {@link #UNPUBLISH_EVENT} tombstones it, and any other read fails. A notice from another collection, or about a new
     * document in none, asks Outline nothing.
     */
    public void refreshDocument(
            DocumentGrant grant,
            String eventName,
            String documentId,
            OutlineDocumentNotice notice,
            EventSteps attempt) {
        var ctx = resolveContext(grant, LimitWaits.DELIVERY).orElse(null);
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
        boolean removes = OutlineEventType.deletesDocument(eventName) || unpublishes;
        if (mirrored.isEmpty() && (removes || archives)) return;
        // An undated lifecycle event cannot prove deletion or archival of the current document, and an unpublish event
        // does not say whether somebody published the document again.
        // Read the provider now instead of applying a replayed event name to newer state.
        if (removes || (archives && notice.updatedAt() == null)) {
            // A failed confirmation must reach the consumer retry before deletion can be applied. Outline shows
            // a draft to few people, so a refusal confirms an unpublish event. For any other event it proves nothing.
            Optional<OutlineDocumentModel> current = ctx.limitWaits()
                    .read(() -> unpublishes
                            ? deletionCheck.findReadableDocument(ctx.grant(), documentId)
                            : outlineApiClient.getDocumentInfo(ctx.grant(), documentId))
                    .filter(OutlineDocumentSyncService::isPublished);
            if (current.isEmpty()) {
                mirrored.filter(d -> !d.isDeleted())
                        .ifPresent(d -> retention.tombstone(
                                ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt(), attempt));
                return;
            }
            if (current.get().getUpdatedAt() == null) return;
            refreshDocument(
                    ctx,
                    current.get().getArchivedAt() == null ? UPDATE_EVENT : ARCHIVE_EVENT,
                    documentId,
                    new OutlineDocumentNotice(
                            current.get().getCollectionId(),
                            current.get().getUpdatedAt(),
                            current.get().getArchivedAt()),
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
                            doc.setArchivedAt(archivedAt);
                            doc.setOutlineUpdatedAt(payloadUpdatedAt);
                        },
                        attempt);
                eventRecorder.record(ctx.grant(), archived, eventName, archivedAt, FoundBy.WEBHOOK, attempt);
            });
            return;
        }
        String noticedCollectionId = notice.collectionId();
        // Not ours to ingest: the document is in a collection that nobody selected, or, as a draft, in none.
        if (noticedCollectionId == null
                ? payloadUpdatedAt != null && mirrored.isEmpty()
                : mirroredCollection(ctx, noticedCollectionId).isEmpty()) {
            return;
        }
        OutlineDocumentModel meta = ctx.limitWaits()
                .read(() -> outlineApiClient.getDocumentInfo(ctx.grant(), documentId))
                .filter(OutlineDocumentSyncService::isPublished)
                .orElse(null);
        if (meta == null) {
            mirrored.filter(d -> !d.isDeleted())
                    .ifPresent(d -> retention.tombstone(
                            ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt(), attempt));
            return;
        }
        if (meta.getCollectionId() == null) {
            return;
        }
        Optional<OutlineCollection> collection = mirroredCollection(ctx, meta.getCollectionId());
        if (collection.isEmpty()) {
            return; // it moved out of the mirrored collections after the event
        }
        Map<String, OutlineDocumentSnapshot> existing = new HashMap<>();
        mirrored.ifPresent(d -> existing.put(documentId, d));
        Instant now = Instant.now();
        if (upsert(ctx, collection.get(), null, meta, existing, /* budget: single doc */ null, now, attempt)
                == UpsertOutcome.INCOMPLETE) return;
        if (!access.isCurrent(ctx.grant())) return;
        // Read the row back rather than recording from `mirrored`: a content version is keyed on
        // the document's hash, and this event records a content change.
        documentRepository
                .findSnapshotByDocumentId(workspaceId, ctx.connectionId(), documentId)
                .ifPresent(refreshed ->
                        eventRecorder.record(ctx.grant(), refreshed, eventName, now, FoundBy.WEBHOOK, attempt));
    }

    private static boolean isPublished(OutlineDocumentModel document) {
        return document.getDeletedAt() == null && document.getPublishedAt() != null;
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
    public void refreshCollectionCatalog(DocumentGrant grant, EventSteps attempt) {
        SyncContext ctx = resolveContext(grant, LimitWaits.DELIVERY).orElse(null);
        if (ctx == null) {
            return;
        }
        try {
            refreshCatalog(ctx, attempt);
        } catch (OutlineApiException e) {
            // Do not renew reader proof on a failed lookup. The next reconcile checks again.
            log.warn("outline.sync: catalog refresh failed for workspaceId={}: {}", grant.workspaceId(), e.toString());
        }
    }

    private record CatalogRead(Long id, String collectionId, long generation) {
        CatalogRead(OutlineCollection row) {
            this(row.getId(), row.getCollectionId(), row.getReaders().getProofGeneration());
        }
    }

    private Map<String, OutlineCollectionModel> refreshCatalog(SyncContext ctx, EventSteps attempt) {
        var registrations =
                mirroredCollections(ctx).stream().map(CatalogRead::new).toList();
        Instant requestedAt = collectionRepository.databaseNow();
        Map<String, OutlineCollectionModel> live = new LinkedHashMap<>();
        Set<String> duplicates = new HashSet<>();
        for (OutlineCollectionModel collection : outlineApiClient.listCollections(ctx.grant(), ctx.limitWaits())) {
            if (collection.getId() != null) {
                if (live.put(collection.getId(), collection) != null) duplicates.add(collection.getId());
            }
        }
        for (CatalogRead row : registrations) {
            OutlineCollectionModel upstream = live.get(row.collectionId());
            mirrorWriter.updateCollection(
                    ctx.grant(),
                    row.collectionId(),
                    "catalog",
                    target -> {
                        if (!Objects.equals(row.id(), target.getId())) return;
                        OutlineCollectionAccess.apply(
                                target,
                                row.generation(),
                                requestedAt,
                                duplicates.contains(row.collectionId()) ? null : upstream);
                        if (upstream == null) return;
                        target.setName(upstream.getName());
                        target.setUrlId(upstream.getUrlId());
                        target.setColor(upstream.getColor());
                        target.setIcon(upstream.getIcon());
                        target.setDescription(
                                OutlineSyncMapping.truncate(upstream.getDescription(), MAX_DESCRIPTION_LENGTH));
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
        } catch (OutlineApiException e) {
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
        // A truncated enumeration throws rather than returning a short list — see OutlineApiClient.
        List<OutlineDocumentModel> metas = outlineApiClient.listDocuments(ctx.grant(), collectionId, ctx.limitWaits());
        Map<String, OutlineSyncMapping.FlatNode> nodeById = new LinkedHashMap<>();
        List<OutlineSyncMapping.FlatNode> flat = new ArrayList<>();
        OutlineSyncMapping.flatten(
                ctx.limitWaits().read(() -> outlineApiClient.listCollectionDocuments(ctx.grant(), collectionId)),
                null,
                flat);
        for (OutlineSyncMapping.FlatNode node : flat) {
            nodeById.put(node.id(), node);
        }
        // Before the first write, so that a collection that stops early still protects these. Archived documents follow
        // with their own listing.
        metas.stream().map(OutlineDocumentModel::getId).filter(Objects::nonNull).forEach(pass.listed::add);
        pass.listed.addAll(nodeById.keySet());

        Set<String> seen = new HashSet<>();
        int skippedForBudget = 0;
        for (OutlineDocumentModel meta : metas) {
            if (cancelled.getAsBoolean()) {
                abortIncomplete(ctx, collectionId, attempt);
                return true;
            }
            if (meta.getId() == null) {
                continue;
            }
            seen.add(meta.getId());
            UpsertOutcome outcome =
                    upsert(ctx, collection, nodeById.get(meta.getId()), meta, existing, pass, now, attempt);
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

        OptionalInt archived = syncArchivedDocuments(ctx, collection, existing, seen, pass, now, cancelled, attempt);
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
                        ctx.grant(), ctx.limitWaits(), collectionId, existing, pass.listed, now, cancelled, attempt)) {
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
        // The sweep and the line above write nothing for a grant that ended, so the run must not report success.
        return access.isCurrent(ctx.grant());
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
            @Nullable OutlineDocumentModel meta,
            Map<String, OutlineDocumentSnapshot> existing,
            @Nullable SyncPass pass,
            Instant now,
            EventSteps attempt) {
        String documentId = node != null ? node.id() : (meta == null ? null : meta.getId());
        if (documentId == null) {
            return UpsertOutcome.UNCHANGED;
        }
        Instant upstreamUpdatedAt = meta == null ? null : meta.getUpdatedAt();
        OutlineDocumentSnapshot existingRow = existing.get(documentId);
        if (existingRow != null && ProviderStateVersion.isOlder(upstreamUpdatedAt, existingRow.outlineUpdatedAt())) {
            return UpsertOutcome.UNCHANGED;
        }

        // Computed once so the skip decision compares against exactly what the mutator would write.
        String desiredCollectionId = collection.getCollectionId();
        String desiredCollectionSlug = OutlineSyncMapping.collectionSlug(collection);
        String desiredParentDocumentId = node != null && node.parentId() != null
                ? node.parentId()
                : (meta == null ? null : meta.getParentDocumentId());
        String desiredTitle =
                node != null && node.title() != null ? node.title() : (meta == null ? null : meta.getTitle());
        String desiredSlug = OutlineSyncMapping.resolveSlug(node, meta);
        Instant desiredArchivedAt = meta == null ? null : meta.getArchivedAt();

        boolean bodyUnchanged = existingRow != null
                && !existingRow.isDeleted()
                && existingRow.contentHash() != null
                && existingRow.outlineUpdatedAt() != null
                && upstreamUpdatedAt != null
                && existingRow.outlineUpdatedAt().equals(upstreamUpdatedAt);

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
        OutlineDocumentModel authored = bodyUnchanged || meta != null
                ? meta
                : ctx.limitWaits()
                        .read(() -> outlineApiClient.getDocumentInfo(ctx.grant(), documentId))
                        .orElse(null);
        if (!bodyUnchanged && authored == null) {
            return UpsertOutcome.UNCHANGED;
        }
        if (!bodyUnchanged && pass != null && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }

        String body = bodyUnchanged
                ? null
                : ctx.limitWaits().read(() -> outlineApiClient.exportDocument(ctx.grant(), documentId));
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
                    if (authored != null) {
                        OutlineSyncMapping.applyAuthorship(doc, authored);
                    }
                    doc.setDeletedAt(null); // revive a previously tombstoned document that reappeared upstream
                    doc.setLastMaterializedAt(now);
                },
                attempt);
        if (written == null) return UpsertOutcome.INCOMPLETE;
        existing.put(documentId, written);
        return bodyUnchanged ? UpsertOutcome.UNCHANGED : UpsertOutcome.EXPORTED;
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
            Map<String, OutlineDocumentSnapshot> existing,
            Set<String> seen,
            SyncPass pass,
            Instant now,
            BooleanSupplier cancelled,
            EventSteps attempt) {
        int skipped = 0;
        List<OutlineDocumentModel> archived =
                outlineApiClient.listArchivedDocuments(ctx.grant(), collection.getCollectionId(), ctx.limitWaits());
        archived.stream()
                .map(OutlineDocumentModel::getId)
                .filter(Objects::nonNull)
                .forEach(pass.listed::add);
        for (OutlineDocumentModel meta : archived) {
            if (cancelled.getAsBoolean()) {
                return OptionalInt.of(skipped);
            }
            if (meta.getId() == null) {
                continue;
            }
            seen.add(meta.getId());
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
            OutlineDocumentModel meta,
            Map<String, OutlineDocumentSnapshot> existing,
            SyncPass pass,
            Instant now,
            EventSteps attempt) {
        String documentId = Objects.requireNonNull(meta.getId(), "Outline document must have an id");
        OutlineDocumentSnapshot snapshot = existing.get(documentId);
        boolean needsExport = snapshot == null || snapshot.isDeleted() || !snapshot.hasBody();
        if (needsExport && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }
        String body = needsExport
                ? ctx.limitWaits().read(() -> outlineApiClient.exportDocument(ctx.grant(), documentId))
                : null;
        String contentHash = body == null ? null : OutlineSyncMapping.sha256Hex(body);

        OutlineDocumentSnapshot written = mirrorWriter.upsertDocument(
                ctx.grant(),
                documentId,
                meta.getUpdatedAt(),
                doc -> {
                    // Somebody unpublished or deleted the document after this pass read the mirror.
                    if (snapshot != null && !snapshot.isDeleted() && doc.isDeleted()) return;
                    if (snapshot != null
                            && ProviderStateVersion.cannotReplace(meta.getUpdatedAt(), doc.getOutlineUpdatedAt())
                            && !Objects.equals(snapshot.version(), doc.getVersion())) return;
                    doc.setOutlineUpdatedAt(meta.getUpdatedAt());
                    doc.setCollectionId(collection.getCollectionId());
                    doc.setCollectionSlug(OutlineSyncMapping.collectionSlug(collection));
                    doc.setParentDocumentId(meta.getParentDocumentId());
                    doc.setTitle(meta.getTitle());
                    doc.setSlug(OutlineSyncMapping.resolveSlug(null, meta));
                    doc.setArchivedAt(meta.getArchivedAt() != null ? meta.getArchivedAt() : now);
                    doc.setDeletedAt(null);
                    if (!needsExport) return;
                    doc.setBodyMarkdown(body);
                    doc.setContentHash(contentHash);
                    doc.setBodyEvictedAt(null);
                    doc.setOutlineUpdatedAt(meta.getUpdatedAt());
                    OutlineSyncMapping.applyAuthorship(doc, meta);
                    doc.setLastMaterializedAt(now);
                },
                attempt);
        if (written == null) return UpsertOutcome.INCOMPLETE;
        existing.put(documentId, written);
        return needsExport ? UpsertOutcome.EXPORTED : UpsertOutcome.UNCHANGED;
    }

    private Optional<SyncContext> resolveContext(DocumentGrant grant, LimitWaits limitWaits) {
        if (access.isUsable(grant)) return Optional.of(new SyncContext(grant, limitWaits));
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

    private static void logRateLimited(long workspaceId, ThrottleException e) {
        // Pause, don't abort: progress committed so far is kept and the remainder resumes next tick. The
        // tombstone pass is intentionally skipped so a document we did not reach is never dropped.
        log.warn(
                "outline.sync: rate-limited for workspaceId={} — pausing this pass (until={})", workspaceId, e.until());
    }

    /** The resolved per-pass call context: the grant, and who waits for a limit. */
    private record SyncContext(DocumentGrant grant, LimitWaits limitWaits) {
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

    /** Export allowance, and the documents listed so far, across this pass's collections. */
    private static final class SyncPass {

        private final Set<String> listed = new HashSet<>();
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
