package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.ProviderTime;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlineAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService.Cleanup;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * The Outline mirror's only write transactions: short {@code REQUIRES_NEW} units that touch nothing but the
 * database, so {@link OutlineDocumentSyncService} can run its enumeration and HTTP calls holding no pooled
 * connection. Holding one across the wire turns a slow-but-alive Outline into pool starvation and a Postgres
 * backend {@code idle in transaction}, blocking vacuum on the mirror.
 *
 * <p>Each one checks the {@link SyncRunFence} after it shares the connection, so a server that lost its sync job stores
 * nothing more.
 *
 * <p>These live apart from {@link OutlineMirrorWriter} because {@code @Transactional} only takes effect across a
 * proxy hop, and the retry layered on top must run outside any transaction — a failed optimistic-lock flush marks
 * its transaction rollback-only, so retrying inside it could never commit.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineMirrorTransactions {

    private static final Logger log = LoggerFactory.getLogger(OutlineMirrorTransactions.class);

    private final ApplicationEventPublisher events;
    private final Outline access;
    private final ItemImports imports;
    private final ItemText itemText;
    private final ItemRelations relations;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineAuthors people;
    private final OutlineDocumentErasure erasure;
    private final StoredEvents inbox;
    private final OutlineMembershipRepository memberships;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Upserts one mirrored document. The row is re-read inside this transaction rather than carried in from the
     * caller's diff, so the write applies to current state and the {@code @Version} window stays narrow.
     *
     * <p>The grant is checked first, and held only at the end: author admission takes its own ordered locks.
     *
     * @return the body-free snapshot of the row as written, so the caller's diff map stays current, or {@code
     *         null} when the grant ended
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable OutlineDocumentSnapshot upsertDocument(
            Access grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventSteps attempt) {
        if (!access.accepts(grant, Outline.Check.CURRENT)) return null;
        long workspaceId = grant.workspaceId();
        long connectionId = grant.connectionId();
        boolean claimed = attempt.claim("outline.document.upsert." + connectionId + "." + documentId);
        var existing =
                documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(workspaceId, connectionId, documentId);
        if (!claimed) return existing.map(OutlineDocumentSnapshot::of).orElse(null);
        OutlineDocument doc = existing.orElseGet(() -> {
            OutlineDocument fresh = new OutlineDocument();
            fresh.setWorkspaceId(workspaceId);
            fresh.setConnectionId(connectionId);
            fresh.setDocumentId(documentId);
            return fresh;
        });
        // A replay of the revision we deleted cannot establish that the document was restored.
        boolean older = doc.isDeleted()
                ? sourceUpdatedAt == null
                        || ProviderStateVersion.cannotReplace(sourceUpdatedAt, doc.getOutlineUpdatedAt())
                : ProviderStateVersion.isOlder(sourceUpdatedAt, doc.getOutlineUpdatedAt());
        var previousArchive = doc.getArchivedAt();
        if (!older) {
            // The privacy check can flush the persistence context. Keep the document out of it until
            // the collection is held. saveAndFlush merges it with its original optimistic version.
            if (existing.isPresent() && entityManager != null) entityManager.detach(doc);
            mutator.accept(doc);
            people.admitAuthors(doc);
        }
        // Disconnect locks the connection before the collection. Take the nonblocking share in that
        // order too, before an insert can wait for the connection through its foreign key.
        if (!locks.tryShare(workspaceId, ConnectionFencingToken.from(grant.grant()))) {
            throw new ObjectOptimisticLockingFailureException(OutlineDocument.class, documentId);
        }
        fence.check();
        // Even a stale delivery can commit an inbox claim.
        if (older) return OutlineDocumentSnapshot.of(doc);
        String collectionId = doc.getCollectionId();
        if (collectionId != null
                && collectionRepository
                        .shareForWrite(workspaceId, connectionId, collectionId, false)
                        .isEmpty()) {
            // Losing the registration must also undo the inbox claim.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return null;
        }
        if (doc.getItemId() == null && !doc.isDeleted()) {
            var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspaceId, grant.teamId(), connectionId);
            var version = new ConnectionVersion(
                    grant.grant().lifecycleGeneration(), grant.grant().credentialGeneration());
            doc.setItemId(imports.supply(source, version, DocumentEvents.DOCUMENT, documentId, null)
                    .itemId());
        }
        var saved = documentRepository.saveAndFlush(doc);
        if (existing.isPresent() && previousArchive == null) archived(saved, attempt);
        var item = saved.getItemId();
        var slug = saved.getSlug();
        var revision = saved.getOutlineRevision();
        if (item != null && revision != null && !saved.isDeleted()) {
            List<URI> links = slug != null && slug.matches("[a-zA-Z0-9_~-]+")
                    ? List.of(URI.create(grant.serverUrl()).resolve("/doc/" + slug))
                    : List.of();
            itemText.stored(
                    new ItemRef(workspaceId, item, DocumentEvents.DOCUMENT, connectionId),
                    PartType.TEXT,
                    revision.toString(),
                    links,
                    // The title is a field of the document. Its words are found with the words of the text.
                    Map.of(
                            "text",
                            Objects.requireNonNullElse(saved.getTitle(), "") + "\n\n"
                                    + Objects.requireNonNullElse(saved.getBodyMarkdown(), "")));
        } else if (item != null) {
            itemText.clear(new ItemRef(workspaceId, item, DocumentEvents.DOCUMENT, connectionId), PartType.TEXT);
        }
        if (item != null) parents(workspaceId, connectionId, documentId);
        return OutlineDocumentSnapshot.of(saved);
    }

    /**
     * Update an <em>existing</em> mirrored document — the tombstone and archive-stamp paths, which must
     * never conjure a row for a document the mirror does not have. A write that tombstones the row also
     * erases the Mentor's answers that read the document, but not the results of its reviews
     * ({@link OutlineDocumentErasure#deletedInOutline}).
     *
     * @return the snapshot as written, or {@code null} when the grant ended or the row is gone (hard-deleted by a
     *         concurrent collection erase); the caller treats that as "nothing left to do"
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable OutlineDocumentSnapshot updateDocument(
            Access grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventSteps attempt) {
        if (!shares(grant)) return null;
        return change(
                grant.workspaceId(),
                grant.connectionId(),
                documentId,
                doc -> sourceUpdatedAt == null
                        || !ProviderStateVersion.cannotReplace(sourceUpdatedAt, doc.getOutlineUpdatedAt()),
                mutator,
                attempt);
    }

    /**
     * Ends the events of a deleted document or collection that still wait, such as for the resume of the workspace, and
     * empties them. For a document, the caller clears the stored copy only after this: a step that stores one commits either
     * before it or not at all.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void endEvents(Cleanup cleanup, EventSteps attempt) {
        var proof = cleanup.proof();
        if (!sharesStored(proof)) return;
        var source = proof.source();
        if (proof instanceof Access && !holdsMark(cleanup, cleanup.registrationId())) return;
        var type = proof instanceof Removal removal ? removal.type() : Resource.COLLECTION;
        if (attempt.claim("outline.deletion.end-events." + cleanup.id()))
            inbox.endAbout(
                    source.workspaceId(), IntegrationKind.OUTLINE, source.connectionId(), type.key(cleanup.id()));
    }

    private boolean holdsMark(Cleanup cleanup, @Nullable Long registration) {
        var source = cleanup.proof().source();
        return collectionRepository
                .shareForWrite(source.workspaceId(), source.connectionId(), cleanup.id(), true)
                .filter(id -> id.equals(registration))
                .isPresent();
    }

    /**
     * A proved deletion needs no key. Keep newer copies, but clear a tie because a late notice of an earlier
     * change can already have the time of the deletion.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearDocument(Removal proof, EventSteps attempt) {
        Instant deletedAt = Objects.requireNonNull(proof.at());
        if (!sharesStored(proof)) return;
        var source = proof.source();
        change(
                source.workspaceId(),
                source.connectionId(),
                proof.id(),
                doc -> !doc.isDeleted() && !ProviderStateVersion.isOlder(deletedAt, doc.getOutlineUpdatedAt()),
                doc -> OutlineMirrorRetentionService.clear(doc, Instant.now(), deletedAt),
                attempt);
    }

    /**
     * Mark and clear in one transaction. A sync needs its exact grant. A deletion proved by a delivery needs no key.
     * Hold even an existing mark until the documents are clear, so a replacement cannot take its place.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markCollectionDeleted(Cleanup cleanup, EventSteps attempt) {
        var proof = cleanup.proof();
        if (proof instanceof Access grant ? !shares(grant) : !sharesStored(proof)) return false;
        String collectionId = cleanup.id();
        var source = proof.source();
        long workspace = source.workspaceId();
        long connection = source.connectionId();
        if (!attempt.claim("outline.collection.cleared." + connection + "." + collectionId)) return true;
        var row = collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace, connection, collectionId)
                .orElse(null);
        if (proof instanceof Access && (row == null || !row.getId().equals(cleanup.registrationId()))) return false;
        if (row != null && row.getState() == MirrorState.DELETED) {
            if (!holdsMark(cleanup, row.getId())) return false;
        } else if (row != null) {
            memberships.delete(row);
            row.setState(MirrorState.DELETED);
            row.setSyncStatus(SyncStatus.COMPLETE);
            row.setLastSyncError("Collection was deleted in Outline");
            collectionRepository.saveAndFlush(row);
        }
        erasure.collectionDeletedInOutline(workspace, connection, collectionId);
        return true;
    }

    private static Address document(long item) {
        return Address.item(DocumentEvents.DOCUMENT.value(), Long.toString(item));
    }

    private void parents(long workspace, long connection, String document) {
        for (var edge : documentRepository.parents(workspace, connection, document)) {
            var targets = Optional.ofNullable(edge.parent()).stream()
                    .map(id -> new ItemRelations.Target(document(id), "parentDocumentId"))
                    .toList();
            relations.replace(
                    workspace,
                    connection,
                    document(edge.child()).at(Long.toString(edge.revision())),
                    "parent",
                    targets);
        }
    }

    private @Nullable OutlineDocumentSnapshot change(
            long workspaceId,
            long connectionId,
            String documentId,
            Predicate<OutlineDocument> applies,
            Consumer<OutlineDocument> mutator,
            EventSteps attempt) {
        return documentRepository
                .findByWorkspaceIdAndConnectionIdAndDocumentId(workspaceId, connectionId, documentId)
                .filter(applies)
                .map(doc -> {
                    if (!attempt.claim("outline.document.update." + connectionId + "." + documentId)) {
                        return OutlineDocumentSnapshot.of(doc);
                    }
                    boolean live = !doc.isDeleted();
                    var previousArchive = doc.getArchivedAt();
                    mutator.accept(doc);
                    OutlineDocument written = documentRepository.saveAndFlush(doc);
                    // After the flush, which holds the row: the other modules take their locks after it.
                    var item = written.getItemId();
                    // An archive removes the revision, so nobody can open the text. Then no search may find it.
                    if (live && item != null && (written.isDeleted() || written.getOutlineRevision() == null)) {
                        itemText.clear(
                                new ItemRef(workspaceId, item, DocumentEvents.DOCUMENT, connectionId), PartType.TEXT);
                        parents(workspaceId, connectionId, documentId);
                    }
                    if (live && written.isDeleted()) erasure.deletedInOutline(workspaceId, written.getId());
                    if (live && previousArchive == null) archived(written, attempt);
                    return OutlineDocumentSnapshot.of(written);
                })
                .orElse(null);
    }

    /** Archive withdraws the listing. Report the transition under the row lock, without reopening the document. */
    private void archived(OutlineDocument document, EventSteps attempt) {
        var at = document.getArchivedAt();
        var id = document.getItemId();
        if (at == null || id == null || document.isDeleted()) return;
        var item = new ItemRef(document.getWorkspaceId(), id, DocumentEvents.DOCUMENT, document.getConnectionId());
        var sync = attempt.eventReceipt() == null;
        events.publishEvent(new ProviderOccasion(
                item,
                EventType.ARCHIVED,
                null,
                at,
                sync ? FoundBy.SYNC : FoundBy.WEBHOOK,
                null,
                null,
                sync ? new ProviderTime(at) : null));
    }

    /**
     * Update a registered collection's bookkeeping (catalog fields, watermarks, sync status, last error).
     * A row that vanished mid-pass (the admin removed the collection from the mirror while the reconcile
     * was walking it) is skipped: there is nothing left to record progress on. So is one that Outline deleted.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateCollection(
            Access grant,
            String collectionId,
            String purpose,
            Consumer<OutlineCollection> mutator,
            EventSteps attempt) {
        if (!shares(grant)) return;
        long workspaceId = grant.workspaceId();
        long connectionId = grant.connectionId();
        if (!attempt.claim("outline.collection." + purpose + "." + connectionId + "." + collectionId)) return;
        collectionRepository
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, collectionId)
                .filter(row -> row.getState() != MirrorState.DELETED)
                .ifPresentOrElse(
                        row -> {
                            var previous = row.selection();
                            mutator.accept(row);
                            if (!previous.equals(row.selection())) memberships.delete(row);
                            collectionRepository.saveAndFlush(row);
                        },
                        () -> log.debug(
                                "outline.sync: collection {} was removed or deleted mid-pass (workspaceId={}) —"
                                        + " skipping its bookkeeping write",
                                collectionId,
                                workspaceId));
    }

    /**
     * The staleness drop: hard-delete tombstoned rows older than {@code cutoff}. Its own read-write
     * transaction — a derived delete inherits Spring Data's {@code readOnly = true} default otherwise and
     * would silently never flush.
     *
     * @return rows deleted
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long dropStaleTombstones(Access grant, Instant cutoff, EventSteps attempt) {
        // Alone: a document that comes back during the deletion would fail the whole step.
        long workspaceId = grant.workspaceId();
        if (locks.hold(workspaceId, ConnectionFencingToken.from(grant.grant())).isEmpty()) return 0;
        fence.check();
        if (!attempt.claim("outline.tombstones.prune." + workspaceId)) return 0;
        return documentRepository.deleteByWorkspaceIdAndDeletedAtBefore(workspaceId, cutoff);
    }

    /** The grant authorizes the mark. The committed mark lets cleanup finish after a pause or key change. */
    private boolean sharesStored(Delivery proof) {
        var source = proof.source();
        if (!locks.shareStored(
                source.workspaceId(), IntegrationKind.OUTLINE, Objects.requireNonNull(source.providerAccountId())))
            return false;
        fence.check();
        return true;
    }

    private boolean shares(Access grant) {
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return false;
        fence.check();
        return true;
    }
}
