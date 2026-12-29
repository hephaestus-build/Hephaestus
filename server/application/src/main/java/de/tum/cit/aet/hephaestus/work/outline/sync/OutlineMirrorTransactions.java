package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Delivery;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Removal;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Resource;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.outline.identity.OutlineRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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

    private final Outline access;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineRosterIdentityResolver people;
    private final OutlineDocumentErasure erasure;
    private final StoredEvents inbox;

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
        boolean older = ProviderStateVersion.isOlder(sourceUpdatedAt, doc.getOutlineUpdatedAt());
        if (!older) {
            // Roster admission can flush the persistence context. Keep the document out of it until
            // the collection is held. saveAndFlush merges it with its original optimistic version.
            if (existing.isPresent() && entityManager != null) entityManager.detach(doc);
            mutator.accept(doc);
            people.admitAuthors(doc);
            // The roster takes the authors' ownership keys, workspace and account rows. Purge
            // takes the workspace before the connection, so never wait for the roster after either share.
            people.recordAuthors(doc);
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
                        .shareForWrite(workspaceId, connectionId, collectionId)
                        .isEmpty()) {
            // Losing the registration must also undo any author admissions and the inbox claim.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return null;
        }
        return OutlineDocumentSnapshot.of(documentRepository.saveAndFlush(doc));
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
     * empties them. The caller looks for the stored documents only after this: a step that stores one commits either
     * before it or not at all.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void endEvents(Delivery proof, Resource resource, String id, EventSteps attempt) {
        if (shares(proof, resource == Resource.COLLECTION ? id : null)
                && attempt.claim("outline.deletion.end-events." + id))
            inbox.endAbout(proof.source().workspaceId(), IntegrationKind.OUTLINE, resource.key(id));
    }

    /**
     * Clears our copy of a deleted document. A deletion reported by Outline needs no key.
     *
     * @param deletedAt when it was deleted: a newer copy stays. A copy with the same time is cleared,
     *     because an earlier notice that Outline sent late already has the time of the deletion. {@code null} clears every
     *     copy.
     * @param collectionId the collection that was deleted with the document in it, or {@code null} when the document
     *     itself was deleted. A document that is in another collection by now stays.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearDocument(
            Delivery proof,
            String documentId,
            @Nullable Instant deletedAt,
            @Nullable String collectionId,
            EventSteps attempt) {
        if (!shares(proof, collectionId)) return;
        var source = proof.source();
        change(
                source.workspaceId(),
                source.connectionId(),
                documentId,
                doc -> !doc.isDeleted()
                        && (deletedAt == null || !ProviderStateVersion.isOlder(deletedAt, doc.getOutlineUpdatedAt()))
                        && (collectionId == null || collectionId.equals(doc.getCollectionId())),
                doc -> OutlineMirrorRetentionService.clear(doc, Instant.now(), deletedAt),
                attempt);
    }

    /**
     * Marks the registered collection as deleted in Outline. From the commit on, no write can put a document in it: this
     * waits for the writes that share the registration, and a later one finds it deleted. So the caller clears the
     * documents after it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markCollectionDeleted(Delivery proof, String collectionId, EventSteps attempt) {
        if (!shares(proof, null)) return false;
        var source = proof.source();
        if (!attempt.claim("outline.collection.deleted." + source.connectionId() + "." + collectionId)) return true;
        var row = collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(
                        source.workspaceId(), source.connectionId(), collectionId)
                .orElse(null);
        if (row == null) return proof instanceof Removal;
        if (row.getState() != MirrorState.DELETED) {
            row.setState(MirrorState.DELETED);
            row.setSyncStatus(SyncStatus.COMPLETE);
            row.setLastSyncError("Collection was deleted in Outline");
            collectionRepository.saveAndFlush(row);
        }
        return true;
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
                    mutator.accept(doc);
                    OutlineDocument written = documentRepository.saveAndFlush(doc);
                    // After the flush, which holds the row: the other modules take their locks after it.
                    if (live && written.isDeleted()) erasure.deletedInOutline(workspaceId, written.getId());
                    return OutlineDocumentSnapshot.of(written);
                })
                .orElse(null);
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
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, collectionId)
                .filter(row -> row.getState() != MirrorState.DELETED)
                .ifPresentOrElse(
                        row -> {
                            mutator.accept(row);
                            collectionRepository.saveAndFlush(row);
                        },
                        () -> log.debug(
                                "outline.sync: collection {} was removed or deleted mid-pass (workspaceId={}) —"
                                        + " skipping its bookkeeping write",
                                collectionId,
                                workspaceId));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean evictBodies(Access grant, List<Long> ids) {
        if (!shares(grant)) return false;
        documentRepository.evictBodies(grant.workspaceId(), ids);
        return true;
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
        if (locks.hold(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))
                .isEmpty()) return 0;
        fence.check();
        long workspaceId = grant.workspaceId();
        if (!attempt.claim("outline.tombstones.prune." + workspaceId)) return 0;
        return documentRepository.deleteByWorkspaceIdAndDeletedAtBefore(workspaceId, cutoff);
    }

    /** The grant authorizes the mark. The committed mark lets cleanup finish after a pause or key change. */
    private boolean shares(Delivery proof, @Nullable String markedCollection) {
        if (proof instanceof Access grant && markedCollection == null) return shares(grant);
        var source = proof.source();
        if (!locks.shareStored(
                source.workspaceId(), IntegrationKind.OUTLINE, Objects.requireNonNull(source.providerAccountId())))
            return false;
        fence.check();
        return proof instanceof Removal
                || collectionRepository
                        .findByWorkspaceIdAndConnectionIdAndCollectionId(
                                source.workspaceId(), source.connectionId(), Objects.requireNonNull(markedCollection))
                        .filter(row -> row.getState() == MirrorState.DELETED)
                        .isPresent();
    }

    private boolean shares(Access grant) {
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return false;
        fence.check();
        return true;
    }
}
