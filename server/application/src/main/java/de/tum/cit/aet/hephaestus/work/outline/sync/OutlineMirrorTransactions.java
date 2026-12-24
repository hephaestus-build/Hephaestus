package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.outline.identity.OutlineRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.workspaces.event.OutlineDocumentsErasedEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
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
 * <p>These live apart from {@link OutlineMirrorWriter} because {@code @Transactional} only takes effect across a
 * proxy hop, and the retry layered on top must run outside any transaction — a failed optimistic-lock flush marks
 * its transaction rollback-only, so retrying inside it could never commit.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineMirrorTransactions {

    private static final Logger log = LoggerFactory.getLogger(OutlineMirrorTransactions.class);

    private final OutlineAccess access;
    private final ConnectionLocks locks;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineRosterIdentityResolver people;
    private final ApplicationEventPublisher events;
    private final StoredEvents inbox;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public OutlineMirrorTransactions(
            OutlineAccess access,
            ConnectionLocks locks,
            OutlineDocumentRepository documentRepository,
            OutlineCollectionRepository collectionRepository,
            OutlineRosterIdentityResolver people,
            ApplicationEventPublisher events,
            StoredEvents inbox) {
        this.access = access;
        this.locks = locks;
        this.documentRepository = documentRepository;
        this.collectionRepository = collectionRepository;
        this.people = people;
        this.events = events;
        this.inbox = inbox;
    }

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
            Grant grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventAttempt attempt) {
        if (!access.isCurrent(grant)) return null;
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
        if (!locks.tryShare(workspaceId, grant.connection())) {
            throw new ObjectOptimisticLockingFailureException(OutlineDocument.class, documentId);
        }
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
     * never conjure a row for a document the mirror does not have. A write that tombstones the row publishes {@link
     * OutlineDocumentsErasedEvent} after it, while this transaction holds the row.
     *
     * @return the snapshot as written, or {@code null} when the grant ended or the row is gone (hard-deleted by a
     *         concurrent collection erase); the caller treats that as "nothing left to do"
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable OutlineDocumentSnapshot updateDocument(
            Grant grant,
            String documentId,
            @Nullable Instant sourceUpdatedAt,
            Consumer<OutlineDocument> mutator,
            EventAttempt attempt) {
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
    public void endEvents(WorkspaceConnectionRef source, String header, String id, EventAttempt attempt) {
        if (sharesStored(source) && attempt.claim("outline.deletion.end-events"))
            inbox.endByHeader(source.workspaceId(), IntegrationKind.OUTLINE, header, id);
    }

    /**
     * Clears our copy of a deleted document. It needs no grant, because it stores nothing new: the workspace can be
     * suspended, and Outline can refuse the key.
     *
     * @param deletedAt when it was deleted: only an older copy is cleared. {@code null} clears every copy.
     * @param collectionId the collection that was deleted with the document in it, or {@code null} when the document
     *     itself was deleted. A document that is in another collection by now stays, and one that is cleared keeps its
     *     version, because {@code deletedAt} is not a change of the document.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearDocument(
            WorkspaceConnectionRef source,
            String documentId,
            @Nullable Instant deletedAt,
            @Nullable String collectionId,
            EventAttempt attempt) {
        if (!sharesStored(source)) return;
        change(
                source.workspaceId(),
                source.connectionId(),
                documentId,
                doc -> !doc.isDeleted()
                        && (deletedAt == null
                                || !ProviderStateVersion.cannotReplace(deletedAt, doc.getOutlineUpdatedAt()))
                        && (collectionId == null || collectionId.equals(doc.getCollectionId())),
                doc -> OutlineMirrorRetentionService.clear(doc, Instant.now(), collectionId == null ? deletedAt : null),
                attempt);
    }

    /** Records on the registered collection that Outline deleted it. Like {@link #clearDocument}, it needs no grant. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordCollectionDeleted(WorkspaceConnectionRef source, String collectionId, EventAttempt attempt) {
        if (!sharesStored(source)
                || !attempt.claim("outline.collection.error." + source.connectionId() + "." + collectionId)) return;
        collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(
                        source.workspaceId(), source.connectionId(), collectionId)
                .ifPresent(row -> {
                    row.setLastSyncError("Collection was deleted in Outline");
                    collectionRepository.saveAndFlush(row);
                });
    }

    private @Nullable OutlineDocumentSnapshot change(
            long workspaceId,
            long connectionId,
            String documentId,
            Predicate<OutlineDocument> applies,
            Consumer<OutlineDocument> mutator,
            EventAttempt attempt) {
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
                    // Published after the row is held: the listener erases the readers of its words.
                    if (live && written.isDeleted())
                        events.publishEvent(
                                new OutlineDocumentsErasedEvent(workspaceId, List.of(written.getId()), false));
                    return OutlineDocumentSnapshot.of(written);
                })
                .orElse(null);
    }

    /**
     * Update a registered collection's bookkeeping (catalog fields, watermarks, sync status, last error).
     * A row that vanished mid-pass (the admin removed the collection from the mirror while the reconcile
     * was walking it) is skipped: there is nothing left to record progress on.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateCollection(
            Grant grant,
            String collectionId,
            String purpose,
            Consumer<OutlineCollection> mutator,
            EventAttempt attempt) {
        if (!shares(grant)) return;
        long workspaceId = grant.workspaceId();
        long connectionId = grant.connectionId();
        if (!attempt.claim("outline.collection." + purpose + "." + connectionId + "." + collectionId)) return;
        collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, collectionId)
                .ifPresentOrElse(
                        row -> {
                            mutator.accept(row);
                            collectionRepository.saveAndFlush(row);
                        },
                        () -> log.debug(
                                "outline.sync: collection {} vanished from the registry mid-pass (workspaceId={}) —"
                                        + " skipping its bookkeeping write",
                                collectionId,
                                workspaceId));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean evictBodies(Grant grant, List<Long> ids) {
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
    public long dropStaleTombstones(Grant grant, Instant cutoff, EventAttempt attempt) {
        // Alone: a document that comes back during the deletion would fail the whole step.
        if (locks.hold(grant.workspaceId(), grant.connection()).isEmpty()) return 0;
        long workspaceId = grant.workspaceId();
        if (!attempt.claim("outline.tombstones.prune." + workspaceId)) return 0;
        return documentRepository.deleteByWorkspaceIdAndDeletedAtBefore(workspaceId, cutoff);
    }

    private boolean sharesStored(WorkspaceConnectionRef source) {
        return locks.shareStored(
                source.workspaceId(), IntegrationKind.OUTLINE, Objects.requireNonNull(source.providerAccountId()));
    }

    private boolean shares(Grant grant) {
        return locks.share(grant.workspaceId(), grant.connection());
    }
}
