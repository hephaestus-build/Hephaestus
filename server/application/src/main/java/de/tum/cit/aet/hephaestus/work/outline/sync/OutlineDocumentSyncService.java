package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineRateLimitedException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineWebhookSubscriptions;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Reconciles a workspace's ENABLED {@code outline_collection} rows into the {@code outline_document} mirror.
 * Four entry paths share one upsert core: {@link #syncWorkspace} (authoritative full reconcile),
 * {@link #syncPendingCollections} (catch-up tick), {@link #syncCollection} (targeted), and
 * {@link #refreshDocument} / {@link #refreshCollectionCatalog} (webhook).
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
 * tombstoning, the deletion-by-absence sweep, and the body-size eviction — lives in
 * {@link OutlineMirrorRetentionService}; this class decides <em>whether</em> those may run, and the rules
 * below are exactly that decision.
 *
 * <p><b>Invariants.</b> Tombstone-by-absence needs BOTH guards to hold. It runs only on a clean pass (full
 * enumeration, nothing skipped for budget): losing visibility of a collection, a truncated enumeration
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

    /** Events that mean "the mirrored body must go away" — no API round-trip needed. */
    private static final Set<String> TOMBSTONE_EVENTS = Set.of("documents.delete", "documents.permanent_delete");

    /** Archive is soft: it stamps {@code archivedAt} and never wipes body/hash/authors. */
    private static final String ARCHIVE_EVENT = "documents.archive";

    private static final String UPDATE_EVENT = "documents.update";

    private static final int MAX_ERROR_LENGTH = 2048;

    /** Matches {@code outline_collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final OutlineAccess access;
    private final OutlineContentClient outlineApiClient;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineWebhookSubscriptions webhookSubscriptions;
    private final OutlineProperties properties;
    private final OutlineMirrorWriter mirrorWriter;
    private final OutlineMirrorRetentionService retention;
    /**
     * Record outside any transaction of ours: submission opens one of its own and locks the workspace inside it. A
     * failed offer never fails the sync, because the ledger row already written is what a later pass re-offers.
     */
    private final OutlineDocumentEventRecorder eventRecorder;

    public OutlineDocumentSyncService(
            OutlineAccess access,
            OutlineContentClient outlineApiClient,
            OutlineDocumentRepository documentRepository,
            OutlineCollectionRepository collectionRepository,
            OutlineWebhookSubscriptions webhookSubscriptions,
            OutlineProperties properties,
            OutlineMirrorWriter mirrorWriter,
            OutlineMirrorRetentionService retention,
            OutlineDocumentEventRecorder eventRecorder) {
        this.access = access;
        this.outlineApiClient = outlineApiClient;
        this.documentRepository = documentRepository;
        this.collectionRepository = collectionRepository;
        this.webhookSubscriptions = webhookSubscriptions;
        this.properties = properties;
        this.mirrorWriter = mirrorWriter;
        this.retention = retention;
        this.eventRecorder = eventRecorder;
    }

    /**
     * Full reconcile of the workspace's mirror against upstream Outline. A no-op when the workspace has
     * no ACTIVE Outline Connection, no server URL, no resolvable token — or no registered collections.
     */
    public void syncWorkspace(Grant grant) {
        syncWorkspace(grant, null, SyncJobType.RECONCILIATION);
    }

    /**
     * Same full reconcile as {@link #syncWorkspace(Grant)}, additionally reporting per-collection progress
     * and checking cooperative cancellation between collections through {@code handle} — the port the
     * unified sync-job runner threads its job handle through. {@code null} behaves exactly like
     * {@link #syncWorkspace(Grant)}.
     *
     * <p>{@code type} is forwarded rather than dropped: it is what decides whether a clean enumeration ends
     * by tombstoning that collection's vanished documents, and it is the only difference between an
     * {@code INITIAL} and a {@code RECONCILIATION} run here — every other step only ever upserts.
     */
    public void syncWorkspace(Grant grant, @Nullable SyncExecutionHandle handle, SyncJobType type) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant).orElse(null);
        if (ctx == null) {
            reportWarning(handle, SyncPhase.CONNECTION, "Connection context is unavailable.", null);
            return;
        }
        Instant now = Instant.now();
        BooleanSupplier cancelled = cancellationOf(handle);
        RuntimeException failure = null;
        try {
            Map<String, OutlineCollectionModel> live = refreshCatalog(ctx);
            List<OutlineCollection> collections =
                    collectionRepository.findForSync(workspaceId, ctx.connectionId(), MirrorState.ENABLED);
            SyncPass pass = new SyncPass(properties.sync().exportBudget());
            Map<String, OutlineDocumentSnapshot> existing = loadExisting(ctx);
            int synced = 0;
            int total = collections.size();
            int done = 0;
            for (OutlineCollection collection : collections) {
                if (handle != null && handle.isCancellationRequested()) {
                    break;
                }
                if (!live.containsKey(collection.getCollectionId())) {
                    // Visibility loss ≠ deletion: never tombstone documents we merely cannot see.
                    recordCollectionError(ctx, collection, "Collection is no longer visible to the Outline API key");
                    reportWarning(
                            handle,
                            SyncPhase.COLLECTIONS,
                            "Collection is no longer visible to the Outline API key.",
                            collection.getName());
                    done++;
                    reportCollectionDone(handle, done, total, collection.getName());
                    continue;
                }
                if (syncOneCollectionRecordingError(ctx, collection, existing, pass, now, type, cancelled)) {
                    synced++;
                } else {
                    reportWarning(
                            handle,
                            SyncPhase.COLLECTIONS,
                            "Collection synchronization did not complete.",
                            collection.getName());
                }
                done++;
                reportCollectionDone(handle, done, total, collection.getName());
            }
            retention.enforceSizeCap(grant);
            long stale = mirrorWriter.dropStaleTombstones(grant, now.minus(properties.staleness()));
            log.info(
                    "outline.sync: workspaceId={} collections={} synced={} budgetLeft={} staleDropped={}",
                    workspaceId,
                    collections.size(),
                    synced,
                    pass.remaining(),
                    stale);
        } catch (OutlineRateLimitedException e) {
            logRateLimited(workspaceId, e);
            reportWarning(
                    handle,
                    SyncPhase.COLLECTIONS,
                    "Collection synchronization stopped at the provider rate limit.",
                    null);
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            // Self-heal the webhook subscription each reconcile, also one that stopped early (Outline
            // auto-disables a subscription after repeated delivery failures). Best-effort: a failed heal must not
            // replace the sync's own outcome, and the registrar's heal tries again within 5 minutes.
            try {
                webhookSubscriptions.ensureSubscription(workspaceId);
            } catch (RuntimeException healFailure) {
                log.warn(
                        "outline.webhook: subscription check failed for workspaceId={}: {}",
                        workspaceId,
                        healFailure.getClass().getSimpleName());
                if (failure != null) {
                    failure.addSuppressed(healFailure);
                }
            }
        }
    }

    /**
     * Syncs only ENABLED collections still {@code PENDING} — the resume path after a budget-exhausted pass.
     * A fully caught-up workspace makes zero API calls.
     *
     * <p>Reports per-collection progress and checks cooperative cancellation between collections through {@code
     * handle} — the port the catch-up sync-job runner threads its job handle through. {@code null} does neither.
     */
    public void syncPendingCollections(Grant grant, @Nullable SyncExecutionHandle handle) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant).orElse(null);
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
        Instant now = Instant.now();
        BooleanSupplier cancelled = cancellationOf(handle);
        SyncPass pass = new SyncPass(properties.sync().exportBudget());
        Map<String, OutlineDocumentSnapshot> existing = loadExisting(ctx);
        int total = pending.size();
        int done = 0;
        try {
            for (OutlineCollection collection : pending) {
                if (handle != null && handle.isCancellationRequested()) {
                    break;
                }
                // The catch-up tick resumes a collection left PENDING by a budget-exhausted reconcile; it is
                // itself a RECONCILIATION job, so a clean pass here may sweep.
                if (!syncOneCollectionRecordingError(
                        ctx, collection, existing, pass, now, SyncJobType.RECONCILIATION, cancelled)) {
                    reportWarning(
                            handle,
                            SyncPhase.COLLECTIONS,
                            "Collection synchronization did not complete.",
                            collection.getName());
                }
                done++;
                reportCollectionDone(handle, done, total, collection.getName());
            }
        } catch (OutlineRateLimitedException e) {
            logRateLimited(workspaceId, e);
            reportWarning(
                    handle,
                    SyncPhase.COLLECTIONS,
                    "Collection synchronization stopped at the provider rate limit.",
                    null);
        }
        // The catch-up tick exports bodies too, so it must also enforce the cap — including after a
        // rate-limited abort, since bodies exported before the pause still count against it.
        retention.enforceSizeCap(grant);
    }

    /**
     * The cooperative-cancellation port for the document-level loops, derived from the enclosing job's
     * handle. The unhandled (scheduled / webhook / targeted-kick) paths get a supplier that never trips.
     */
    private static BooleanSupplier cancellationOf(@Nullable SyncExecutionHandle handle) {
        return handle == null ? () -> false : handle::isCancellationRequested;
    }

    /** Marks the enclosing job partially successful; no-op on the unhandled (scheduled/webhook) paths. */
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

    /** Targeted sync of one registered collection (the admin-registration kick). No-op unless ENABLED. */
    public void syncCollection(Grant grant, String collectionId) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant).orElse(null);
        if (ctx == null) {
            return;
        }
        Optional<OutlineCollection> collection = collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                workspaceId, ctx.connectionId(), collectionId);
        if (collection.isEmpty() || !collection.get().isEnabled()) {
            return;
        }
        try {
            syncOneCollectionRecordingError(
                    ctx,
                    collection.get(),
                    loadExisting(ctx),
                    new SyncPass(properties.sync().exportBudget()),
                    Instant.now(),
                    // A targeted single-collection pass is a full enumeration of that collection — reconciling
                    // it, not populating a fresh mirror.
                    SyncJobType.RECONCILIATION,
                    // No job owns the targeted kick (fire-and-forget off the admin request thread), so there is
                    // nothing to cancel it from.
                    cancellationOf(null));
        } catch (OutlineRateLimitedException e) {
            logRateLimited(workspaceId, e);
        }
    }

    /**
     * Webhook targeted refresh of one document (≤2 API calls) — no pre-fetched metadata available.
     * Equivalent to {@link #refreshDocument(Grant, String, String, OutlineDocumentModel)}
     * with a {@code null} {@code prefetchedMeta}.
     */
    public void refreshDocument(Grant grant, String eventName, String documentId) {
        refreshDocument(grant, eventName, documentId, null);
    }

    /**
     * Webhook targeted refresh of one document. Delete-shaped events tombstone and {@link #ARCHIVE_EVENT}
     * stamps {@code archivedAt}, both without an API call; anything else upserts if the document's
     * collection is mirrored, and a vanished document tombstones.
     *
     * <p>{@code prefetchedMeta} is the payload's own {@code model}, authenticated by the envelope's HMAC, so
     * a usable one is trusted and the {@code documents.info} round-trip is skipped. The body still exports
     * if the mirror needs it, since the payload never carries content.
     */
    public void refreshDocument(
            Grant grant, String eventName, String documentId, @Nullable OutlineDocumentModel prefetchedMeta) {
        var ctx = resolveContext(grant).orElse(null);
        if (ctx == null) return;
        refreshDocument(
                ctx,
                eventName,
                documentId,
                prefetchedMeta,
                UPDATE_EVENT.equals(eventName) && DeliveryInbox.current().isDispatching());
    }

    private void refreshDocument(
            SyncContext ctx,
            String eventName,
            String documentId,
            @Nullable OutlineDocumentModel prefetchedMeta,
            boolean recordReconciledUpdate) {
        long workspaceId = ctx.workspaceId();
        if (documentId == null || documentId.isBlank()) {
            return;
        }
        Optional<OutlineDocumentSnapshot> mirrored =
                documentRepository.findSnapshotByDocumentId(workspaceId, ctx.connectionId(), documentId);
        if (mirrored.isEmpty() && (TOMBSTONE_EVENTS.contains(eventName) || ARCHIVE_EVENT.equals(eventName))) return;
        // An undated lifecycle event cannot prove deletion or archival of the current document.
        // Read the provider now instead of applying a replayed event name to newer state.
        if ((TOMBSTONE_EVENTS.contains(eventName) || ARCHIVE_EVENT.equals(eventName))
                && (prefetchedMeta == null || prefetchedMeta.getUpdatedAt() == null)) {
            // A failed confirmation must reach the consumer retry before deletion can be applied.
            Optional<OutlineDocumentModel> current =
                    read(ctx, token -> outlineApiClient.getDocumentInfo(ctx.serverUrl(), token, documentId));
            if (current.isEmpty() || current.get().getDeletedAt() != null) {
                mirrored.filter(d -> !d.isDeleted())
                        .ifPresent(d -> retention.tombstone(
                                ctx.grant(), documentId, Instant.now(), null, d.outlineUpdatedAt()));
                return;
            }
            if (current.get().getUpdatedAt() == null) return;
            refreshDocument(
                    ctx,
                    current.get().getArchivedAt() == null ? UPDATE_EVENT : ARCHIVE_EVENT,
                    documentId,
                    current.get(),
                    false);
            return;
        }
        // Reject older payloads before resuming a committed step, but let a tied retry finish its event.
        Instant payloadUpdatedAt = prefetchedMeta == null ? null : prefetchedMeta.getUpdatedAt();
        if (prefetchedMeta != null
                && mirrored.isPresent()
                && ProviderStateVersion.isOlder(payloadUpdatedAt, mirrored.get().outlineUpdatedAt())) {
            log.debug("Skipped stale Outline delivery: workspaceId={}, event={}", workspaceId, eventName);
            return;
        }
        // A mirror write can commit before its event transaction. Finish that event on redelivery.
        if (DeliveryInbox.current().completed("outline.document.upsert." + ctx.connectionId() + "." + documentId)
                || DeliveryInbox.current()
                        .completed("outline.document.update." + ctx.connectionId() + "." + documentId)) {
            mirrored.ifPresent(document -> {
                Instant archivedAt = document.archivedAt();
                Instant occurredAt = ARCHIVE_EVENT.equals(eventName) && archivedAt != null
                        ? archivedAt
                        : DeliveryInbox.current().receivedAtOr(Instant.now());
                eventRecorder.record(ctx.grant(), document, eventName, occurredAt, FoundBy.WEBHOOK);
            });
            return;
        }
        if (prefetchedMeta != null
                && mirrored.isPresent()
                && ProviderStateVersion.cannotReplace(
                        payloadUpdatedAt, mirrored.get().outlineUpdatedAt())
                && (mirrored.get().hasBody()
                        || TOMBSTONE_EVENTS.contains(eventName)
                        || ARCHIVE_EVENT.equals(eventName))) {
            // Older versions have already returned. Reconciliation can store this version without its occasion.
            var document = mirrored.get();
            if (recordReconciledUpdate
                    && documentId.equals(prefetchedMeta.getId())
                    && document.collectionId().equals(prefetchedMeta.getCollectionId())
                    && collectionRepository
                            .findByWorkspaceIdAndConnectionIdAndCollectionId(
                                    workspaceId, ctx.connectionId(), document.collectionId())
                            .filter(OutlineCollection::isEnabled)
                            .isPresent()) {
                eventRecorder.record(
                        ctx.grant(),
                        document,
                        eventName,
                        DeliveryInbox.current().receivedAtOr(Instant.now()),
                        FoundBy.WEBHOOK);
                return;
            }
            log.debug("Skipped stale Outline delivery: workspaceId={}, event={}", workspaceId, eventName);
            return;
        }
        if (TOMBSTONE_EVENTS.contains(eventName)) {
            mirrored.filter(d -> !d.isDeleted())
                    .ifPresent(
                            d -> retention.tombstone(ctx.grant(), documentId, Instant.now(), null, payloadUpdatedAt));
            return;
        }
        if (ARCHIVE_EVENT.equals(eventName)) {
            Instant archivedAt = prefetchedMeta != null && prefetchedMeta.getArchivedAt() != null
                    ? prefetchedMeta.getArchivedAt()
                    : Instant.now();
            if (payloadUpdatedAt == null) return;
            mirrored.filter(d -> !d.isDeleted()).ifPresent(d -> {
                var archived = mirrorWriter.updateDocument(ctx.grant(), documentId, payloadUpdatedAt, doc -> {
                    doc.setArchivedAt(archivedAt);
                    doc.setOutlineUpdatedAt(payloadUpdatedAt);
                });
                eventRecorder.record(ctx.grant(), archived, eventName, archivedAt, FoundBy.WEBHOOK);
            });
            return;
        }
        try {
            OutlineDocumentModel meta;
            if (prefetchedMeta != null && prefetchedMeta.getId() != null && prefetchedMeta.getCollectionId() != null) {
                meta = prefetchedMeta;
            } else {
                Optional<OutlineDocumentModel> info =
                        read(ctx, token -> outlineApiClient.getDocumentInfo(ctx.serverUrl(), token, documentId));
                if (info.isEmpty()) {
                    mirrored.filter(d -> !d.isDeleted())
                            .ifPresent(d -> retention.tombstone(ctx.grant(), documentId, Instant.now(), null, null));
                    return;
                }
                meta = info.get();
            }
            if (meta.getCollectionId() == null) {
                return;
            }
            Optional<OutlineCollection> collection =
                    collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                            workspaceId, ctx.connectionId(), meta.getCollectionId());
            if (collection.isEmpty() || !collection.get().isEnabled()) {
                return; // the document lives outside the mirrored collections — not ours to ingest
            }
            Map<String, OutlineDocumentSnapshot> existing = new HashMap<>();
            mirrored.ifPresent(d -> existing.put(documentId, d));
            Instant now = Instant.now();
            if (upsert(ctx, collection.get(), null, meta, existing, /* budget: single doc */ null, now)
                    == UpsertOutcome.INCOMPLETE) return;
            if (access.current(ctx.grant()).isEmpty()) return;
            // Read the row back rather than recording from `mirrored`: a content version is keyed on
            // the document's hash, and this event records a content change.
            documentRepository
                    .findSnapshotByDocumentId(workspaceId, ctx.connectionId(), documentId)
                    .ifPresent(
                            refreshed -> eventRecorder.record(ctx.grant(), refreshed, eventName, now, FoundBy.WEBHOOK));
        } catch (OutlineRateLimitedException e) {
            logRateLimited(workspaceId, e);
        }
    }

    /**
     * Webhook collection-event refresh. {@code collections.delete} tombstones the mirrored collection's
     * documents and records the deletion on the row (the row itself stays — removing it is the admin's
     * call); create/update refresh the mirrored rows' catalog fields with one {@code collections.list}.
     */
    public void refreshCollectionCatalog(Grant grant, String eventName, @Nullable String collectionId) {
        long workspaceId = grant.workspaceId();
        SyncContext ctx = resolveContext(grant).orElse(null);
        if (ctx == null) {
            return;
        }
        if ("collections.delete".equals(eventName)) {
            if (collectionId == null || collectionId.isBlank()) {
                return;
            }
            collectionRepository
                    .findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, ctx.connectionId(), collectionId)
                    .ifPresent(collection -> {
                        Instant now = Instant.now();
                        for (OutlineDocumentSnapshot doc : documentRepository.findSnapshotsByCollectionId(
                                workspaceId, ctx.connectionId(), collection.getCollectionId())) {
                            if (!doc.isDeleted()) {
                                retention.tombstone(ctx.grant(), doc.documentId(), now, null, null);
                            }
                        }
                        recordCollectionError(ctx, collection, "Collection was deleted in Outline");
                    });
            return;
        }
        try {
            refreshCatalog(ctx);
        } catch (OutlineRateLimitedException e) {
            logRateLimited(workspaceId, e);
        } catch (OutlineApiException e) {
            // Catalog fields are cosmetic; the periodic reconcile refreshes them anyway.
            log.warn("outline.sync: catalog refresh failed for workspaceId={}: {}", workspaceId, e.toString());
        }
    }

    private Map<String, OutlineCollectionModel> refreshCatalog(SyncContext ctx) {
        Map<String, OutlineCollectionModel> live = new LinkedHashMap<>();
        for (OutlineCollectionModel collection :
                read(ctx, token -> outlineApiClient.listCollections(ctx.serverUrl(), token))) {
            if (collection.getId() != null) {
                live.put(collection.getId(), collection);
            }
        }
        for (OutlineCollection row : mirroredCollections(ctx)) {
            OutlineCollectionModel upstream = live.get(row.getCollectionId());
            if (upstream == null) {
                continue;
            }
            writeCollection(ctx, row, "catalog", target -> {
                target.setName(upstream.getName());
                target.setUrlId(upstream.getUrlId());
                target.setColor(upstream.getColor());
                target.setIcon(upstream.getIcon());
                target.setDescription(OutlineSyncMapping.truncate(upstream.getDescription(), MAX_DESCRIPTION_LENGTH));
            });
        }
        return live;
    }

    /**
     * Syncs one collection, recording a per-collection API failure as {@code lastSyncError} so the remaining
     * collections still run. Rate limits propagate and abort the whole pass.
     *
     * @return whether the pass avoided API failures and lost document writes
     */
    private boolean syncOneCollectionRecordingError(
            SyncContext ctx,
            OutlineCollection collection,
            Map<String, OutlineDocumentSnapshot> existing,
            SyncPass pass,
            Instant now,
            SyncJobType type,
            BooleanSupplier cancelled) {
        try {
            return syncOneCollection(ctx, collection, existing, pass, now, type, cancelled);
        } catch (OutlineRateLimitedException e) {
            throw e;
        } catch (OutlineApiException e) {
            String message = e.getMessage() == null ? "Outline API call failed" : e.getMessage();
            // A real gap in the mirror — log for ops in addition to the lastSyncError the admin surface reads.
            // The admin surface reads the message from lastSyncError; the shared log keeps the failure class.
            log.warn(
                    "outline.sync: collection sync failed for workspaceId={}, collectionId={}: {}",
                    ctx.workspaceId(),
                    collection.getCollectionId(),
                    e.getClass().getSimpleName());
            recordCollectionError(ctx, collection, message);
            return false;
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
            BooleanSupplier cancelled) {
        String collectionId = collection.getCollectionId();
        // documents.list is newest-first, so the budget is spent on the most recently edited documents.
        // A truncated enumeration throws rather than returning a short list — see OutlineApiClient.
        List<OutlineDocumentModel> metas =
                read(ctx, token -> outlineApiClient.listDocuments(ctx.serverUrl(), token, collectionId));
        Map<String, OutlineSyncMapping.FlatNode> nodeById = new LinkedHashMap<>();
        List<OutlineSyncMapping.FlatNode> flat = new ArrayList<>();
        OutlineSyncMapping.flatten(
                read(ctx, token -> outlineApiClient.listCollectionDocuments(ctx.serverUrl(), token, collectionId)),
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
                abortIncomplete(ctx, collection, collectionId);
                return true;
            }
            if (meta.getId() == null) {
                continue;
            }
            seen.add(meta.getId());
            UpsertOutcome outcome = upsert(ctx, collection, nodeById.get(meta.getId()), meta, existing, pass, now);
            if (outcome == UpsertOutcome.INCOMPLETE) {
                abortIncomplete(ctx, collection, collectionId);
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
                abortIncomplete(ctx, collection, collectionId);
                return true;
            }
            if (!seen.add(node.id())) {
                continue;
            }
            UpsertOutcome outcome = upsert(ctx, collection, node, null, existing, pass, now);
            if (outcome == UpsertOutcome.INCOMPLETE) {
                abortIncomplete(ctx, collection, collectionId);
                return false;
            }
            if (outcome == UpsertOutcome.SKIPPED_FOR_BUDGET) {
                skippedForBudget++;
            }
        }

        OptionalInt archived = syncArchivedDocuments(ctx, collection, existing, seen, pass, now, cancelled);
        if (archived.isEmpty()) {
            abortIncomplete(ctx, collection, collectionId);
            return false;
        }
        skippedForBudget += archived.getAsInt();
        if (cancelled.getAsBoolean()) {
            // The archived pass may have stopped part-way, so `seen` is short by an unknown number of
            // archived documents — exactly the rows the sweep must never touch.
            abortIncomplete(ctx, collection, collectionId);
            return true;
        }

        // Coverage counters are written on EVERY full enumeration (clean or budget-exhausted): the seen
        // set is complete either way — only exports were skipped, never the enumeration itself.
        int documentsUpstream = seen.size();
        int skipped = skippedForBudget;
        if (skipped > 0) {
            writeCollection(ctx, collection, "progress", target -> {
                target.setDocumentsUpstream(documentsUpstream);
                target.setExportsSkippedForBudget(skipped);
                target.setSyncStatus(SyncStatus.PENDING);
            });
            return true;
        }
        // Tombstone-by-absence — RECONCILIATION only, the same rule the SCM deletion sweeps obey, and the
        // one thing that makes RECONCILIATION different from INITIAL here. Everything above only upserts,
        // so an INITIAL run still populates the mirror fully; it just never infers a deletion from a mirror
        // it is only half-way through building. The budget-exhausted return above is the other, independent
        // guard: an incomplete enumeration deletes nothing regardless of job type.
        // A document that another collection already listed has moved, not vanished. When that collection stopped
        // before it wrote the move, the mirrored row still names this one.
        int tombstoned = type == SyncJobType.RECONCILIATION
                ? retention.tombstoneVanished(ctx.grant(), collectionId, existing, pass.listed, now)
                : 0;
        if (tombstoned > 0) {
            log.info(
                    "outline.sync: tombstoned {} vanished document(s) in collection {} (workspaceId={})",
                    tombstoned,
                    collectionId,
                    ctx.workspaceId());
        }
        writeCollection(ctx, collection, "progress", target -> {
            target.setDocumentsUpstream(documentsUpstream);
            target.setExportsSkippedForBudget(skipped);
            target.setDocumentsSyncedAt(now);
            target.setSyncStatus(SyncStatus.COMPLETE);
            target.setLastSyncError(null);
        });
        // The sweep and the line above write nothing for a grant that ended, so the run must not report success.
        return access.current(ctx.grant()).isPresent();
    }

    /**
     * The exit an aborted enumeration takes: mark the collection PENDING and write nothing else.
     *
     * <p>Deliberately writes no coverage counters and no {@code documentsSyncedAt} — both describe a complete
     * enumeration, and this one is not. PENDING is what makes the catch-up tick pick the collection back up,
     * so a cancelled job leaves the mirror converging rather than frozen mid-collection.
     */
    private void abortIncomplete(SyncContext ctx, OutlineCollection collection, String collectionId) {
        log.info(
                "outline.sync: collection sync incomplete for workspaceId={}, collectionId={} — left PENDING",
                ctx.workspaceId(),
                collectionId);
        writeCollection(ctx, collection, "incomplete", target -> target.setSyncStatus(SyncStatus.PENDING));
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
            Instant now) {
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
                : read(ctx, token -> outlineApiClient.getDocumentInfo(ctx.serverUrl(), token, documentId))
                        .orElse(null);
        if (!bodyUnchanged && authored == null) {
            return UpsertOutcome.UNCHANGED;
        }
        if (!bodyUnchanged && pass != null && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }

        String body = bodyUnchanged
                ? null
                : read(ctx, token -> outlineApiClient.exportDocument(ctx.serverUrl(), token, documentId));
        String contentHash = body == null ? null : OutlineSyncMapping.sha256Hex(body);

        OutlineDocumentSnapshot written =
                mirrorWriter.upsertDocument(ctx.grant(), documentId, upstreamUpdatedAt, doc -> {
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
                });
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
            BooleanSupplier cancelled) {
        int skipped = 0;
        List<OutlineDocumentModel> archived = read(
                ctx,
                token -> outlineApiClient.listArchivedDocuments(ctx.serverUrl(), token, collection.getCollectionId()));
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
            UpsertOutcome outcome = upsertArchived(ctx, collection, meta, existing, pass, now);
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
            Instant now) {
        String documentId = Objects.requireNonNull(meta.getId(), "Outline document must have an id");
        OutlineDocumentSnapshot snapshot = existing.get(documentId);
        boolean needsExport = snapshot == null || snapshot.isDeleted() || !snapshot.hasBody();
        if (needsExport && !pass.tryConsume()) {
            return UpsertOutcome.SKIPPED_FOR_BUDGET;
        }
        String body = needsExport
                ? read(ctx, token -> outlineApiClient.exportDocument(ctx.serverUrl(), token, documentId))
                : null;
        String contentHash = body == null ? null : OutlineSyncMapping.sha256Hex(body);

        OutlineDocumentSnapshot written =
                mirrorWriter.upsertDocument(ctx.grant(), documentId, meta.getUpdatedAt(), doc -> {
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
                });
        if (written == null) return UpsertOutcome.INCOMPLETE;
        existing.put(documentId, written);
        return needsExport ? UpsertOutcome.EXPORTED : UpsertOutcome.UNCHANGED;
    }

    private <T extends @Nullable Object> T read(SyncContext ctx, Function<String, T> request) {
        return ctx.grant().call(access, () -> request.apply(ctx.bearer().token()));
    }

    private Optional<SyncContext> resolveContext(Grant grant) {
        var context = access.current(grant)
                .flatMap(install -> install.bearer().map(bearer -> new SyncContext(grant, bearer)));
        if (context.isEmpty()) {
            log.warn(
                    "outline.sync: no matching active connection with a usable key for workspaceId={}",
                    grant.workspaceId());
        }
        return context;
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

    /**
     * Persist a mutation of a registered collection's bookkeeping row in its own short transaction. The
     * mutator runs against the row as re-read inside that transaction, never against the possibly-stale
     * copy this pass is iterating — which is also what makes it safely replayable on a lock conflict.
     */
    private void writeCollection(
            SyncContext ctx, OutlineCollection collection, String purpose, Consumer<OutlineCollection> mutator) {
        mirrorWriter.updateCollection(ctx.grant(), collection.getCollectionId(), purpose, mutator);
    }

    /** Record a per-collection failure on the admin-facing {@code lastSyncError}, clamped to the column width. */
    private void recordCollectionError(SyncContext ctx, OutlineCollection collection, String message) {
        String clamped = OutlineSyncMapping.truncate(message, MAX_ERROR_LENGTH);
        writeCollection(ctx, collection, "error", target -> target.setLastSyncError(clamped));
    }

    private static void logRateLimited(long workspaceId, OutlineRateLimitedException e) {
        // Pause, don't abort: progress committed so far is kept and the remainder resumes next tick. The
        // tombstone pass is intentionally skipped so a document we did not reach is never dropped.
        log.warn(
                "outline.sync: rate-limited for workspaceId={} — pausing this pass (retryAfter={})",
                workspaceId,
                e.getRetryAfter());
    }

    /** The resolved per-pass call context: workspace, install, host, and a decrypted token. */
    private record SyncContext(Grant grant, BearerToken bearer) {
        String serverUrl() {
            return grant.serverUrl();
        }

        long workspaceId() {
            return grant.workspaceId();
        }

        long connectionId() {
            return grant.connectionId();
        }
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
