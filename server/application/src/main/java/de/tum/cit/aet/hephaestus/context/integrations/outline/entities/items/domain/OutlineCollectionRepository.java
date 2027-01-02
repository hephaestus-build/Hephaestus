package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for the mirrored-collection registry ({@link OutlineCollection}).
 *
 * <p>Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires. {@link #deleteByWorkspaceId(Long)} is the bulk-erase
 * used by workspace teardown.
 */
@Transactional(readOnly = true)
public interface OutlineCollectionRepository extends JpaRepository<OutlineCollection, Long> {
    Optional<OutlineCollection> findByWorkspaceIdAndId(Long workspaceId, Long id);

    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceId(Long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceIdAndConnectionId(Long workspaceId, Long connectionId);

    List<OutlineCollection> findByWorkspaceIdOrderByCreatedAtAsc(Long workspaceId);

    /** One connection's registered collections — the unified sync-observability resource rows. */
    List<OutlineCollection> findByWorkspaceIdAndConnectionId(Long workspaceId, Long connectionId);

    /** Whether the list of readers of a registered collection is too old, so that nobody can open its documents now. */
    @Query("""
            SELECT count(c) > 0 FROM OutlineCollection c
            WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId AND c.state = MirrorState.ENABLED
              AND (c.readersSyncedAt IS NULL OR c.readersSyncedAt <= :since)
            """)
    boolean hasStaleReaders(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("since") Instant since);

    /** A change of access holds the connection first, then the registrations in the same order as erasure. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<OutlineCollection> findLockedByWorkspaceIdAndConnectionIdOrderByIdAsc(Long workspaceId, Long connectionId);

    Optional<OutlineCollection> findByWorkspaceIdAndConnectionIdAndCollectionId(
            Long workspaceId, Long connectionId, String collectionId);

    /** After the connection lock. A bookkeeping write must not cause a catalog withdrawal to lose its retry. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OutlineCollection> findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
            Long workspaceId, Long connectionId, String collectionId);

    /**
     * Locks the registration before its removal locks the collection's documents, so a mirror write into the collection
     * waits for the removal and then finds no registration ({@link #shareForWrite}).
     */
    @Query(value = """
            SELECT id FROM outline.collection
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND collection_id = :collectionId
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Long> lockForRemoval(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("collectionId") String collectionId);

    /**
     * Locks every registration of the workspace, in id order, before a disconnect or a purge locks its documents
     * ({@link #lockForRemoval}).
     */
    @Query(value = """
            SELECT id FROM outline.collection WHERE workspace_id = :workspaceId ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<Long> lockWorkspaceForRemoval(@Param("workspaceId") long workspaceId);

    /**
     * Share the registration before the document. Cleanup needs the deletion mark. A write needs its absence.
     * Do not flush the modified document before this lock, or the removal can wait for it in the opposite order.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            SELECT id FROM outline.collection
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND collection_id = :collectionId
              AND (state = 'DELETED') = :deleted
            FOR SHARE
            """, nativeQuery = true)
    Optional<Long> shareForWrite(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("collectionId") String collectionId,
            @Param("deleted") boolean deleted);

    /**
     * The collections one sync pass walks: ENABLED rows for the workspace's install, stalest
     * first ({@code NULLS FIRST} puts never-synced collections at the front).
     */
    @Query("SELECT c FROM OutlineCollection c WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId "
            + "AND c.state = :state ORDER BY c.documentsSyncedAt ASC NULLS FIRST, c.id ASC")
    List<OutlineCollection> findForSync(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("state") MirrorState state);

    /**
     * Whether an ENABLED collection still awaits a clean pass, or a document its comments or saved versions. A collection
     * whose last read failed is left out: its page shows the error, and the next job reads it again, whatever asked for
     * that job.
     */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM outline.collection c
                WHERE c.workspace_id=:workspaceId AND c.connection_id=:connectionId
                  AND c.state='ENABLED' AND c.sync_status='PENDING' AND c.last_sync_error IS NULL)
              OR EXISTS (SELECT 1
            """ + OutlineDocumentRepository.LISTS_WAIT + ")")
    boolean existsWaiting(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** The time of a pass. A job compares it with its own start, which the database wrote. */
    @WorkspaceAgnostic("Reads the clock of the database and no table")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseNow();
}
