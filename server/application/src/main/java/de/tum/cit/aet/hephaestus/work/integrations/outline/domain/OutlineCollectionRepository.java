package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.SyncStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/**
 * Repository for the mirrored-collection registry ({@link OutlineCollection}).
 *
 * <p>Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires. {@link #deleteByWorkspaceId(Long)} is the bulk-erase
 * used by workspace teardown.
 */
public interface OutlineCollectionRepository extends JpaRepository<OutlineCollection, Long> {
    long deleteByWorkspaceId(Long workspaceId);

    long deleteByWorkspaceIdAndConnectionId(Long workspaceId, Long connectionId);

    List<OutlineCollection> findByWorkspaceIdOrderByCreatedAtAsc(Long workspaceId);

    /** One connection's registered collections — the unified sync-observability resource rows. */
    List<OutlineCollection> findByWorkspaceIdAndConnectionId(Long workspaceId, Long connectionId);

    /** Whether the list of readers of a registered collection is too old, so that nobody can open its documents now. */
    @Query("""
            SELECT count(c) > 0 FROM OutlineCollection c
            WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId AND c.state = MirrorState.ENABLED
              AND (c.readers.readersSyncedAt IS NULL OR c.readers.readersSyncedAt <= :since)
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
            SELECT id FROM outline_collection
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
            SELECT id FROM outline_collection WHERE workspace_id = :workspaceId ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<Long> lockWorkspaceForRemoval(@Param("workspaceId") long workspaceId);

    /**
     * Share the registration before the document. Cleanup needs the deletion mark. A write needs its absence.
     * Do not flush the modified document before this lock, or the removal can wait for it in the opposite order.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            SELECT id FROM outline_collection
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

    /** ENABLED rows still awaiting their first clean pass, for a job that reads only the sources that wait. */
    List<OutlineCollection> findByWorkspaceIdAndStateAndSyncStatus(
            Long workspaceId, MirrorState state, SyncStatus syncStatus);

    /**
     * Whether an ENABLED collection still awaits a clean pass. One whose last read failed is left out: its page shows the
     * error, and the next job reads it again, whatever asked for that job.
     */
    @Query("SELECT COUNT(c) > 0 FROM OutlineCollection c WHERE c.workspaceId = :workspaceId "
            + "AND c.connectionId = :connectionId AND c.state = ENABLED AND c.syncStatus = PENDING "
            + "AND c.lastSyncError IS NULL")
    boolean existsWaiting(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /**
     * Takes each entry of a subject out of the lists of one connection. The version rises, so a sync write that read a
     * row before this fails and reads it again.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE outline_collection t SET access_sources = jsonb_set(t.access_sources, '{people}', COALESCE((
                SELECT jsonb_agg(entry.value) FROM jsonb_array_elements(t.access_sources -> 'people') AS entry(value)
                WHERE entry.value ->> 'subject' <> :subject), '[]'::jsonb)),
              version = version + 1
            WHERE t.workspace_id = :workspaceId AND t.connection_id = :connectionId
              AND EXISTS (SELECT 1 FROM jsonb_array_elements(t.access_sources -> 'people') AS entry(value)
                WHERE entry.value ->> 'subject' = :subject)
            """, nativeQuery = true)
    int forgetAccessSubject(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("subject") String subject);

    /** The time of a pass. A job compares it with its own start, which the database wrote. */
    @WorkspaceAgnostic("Reads the clock of the database and no table")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseNow();
}
