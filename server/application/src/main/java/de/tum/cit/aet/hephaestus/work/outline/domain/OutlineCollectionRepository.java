package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.SyncStatus;
import jakarta.persistence.QueryHint;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/**
 * Repository for the mirrored-collection registry ({@link OutlineCollection}).
 *
 * <p>Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires. {@link #deleteByWorkspaceId(Long)} is the bulk-erase
 * used by workspace teardown; {@link #findDistinctWorkspaceIdsWithPendingSync()} is the
 * unscoped fan-out enumeration the catch-up tick runs (native, workspace-agnostic caller).
 */
public interface OutlineCollectionRepository extends JpaRepository<OutlineCollection, Long> {
    long deleteByWorkspaceId(Long workspaceId);

    List<OutlineCollection> findByWorkspaceIdOrderByCreatedAtAsc(Long workspaceId);

    /** One connection's registered collections — the unified sync-observability resource rows. */
    List<OutlineCollection> findByWorkspaceIdAndConnectionId(Long workspaceId, Long connectionId);

    Optional<OutlineCollection> findByWorkspaceIdAndConnectionIdAndCollectionId(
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
     * Shares the registration of the collection a mirror write puts a document in, after the write fence and before the
     * document. Empty when the collection is not registered or Outline deleted it, also when that was stored while this
     * waited. The query does not flush: the caller has changed the document, and a flush now would lock its row before the registration.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            SELECT id FROM outline_collection
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND collection_id = :collectionId
              AND state <> 'DELETED'
            FOR SHARE
            """, nativeQuery = true)
    Optional<Long> shareForWrite(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("collectionId") String collectionId);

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

    /** ENABLED rows still awaiting their first clean pass — the catch-up tick's per-workspace worklist. */
    List<OutlineCollection> findByWorkspaceIdAndStateAndSyncStatus(
            Long workspaceId, MirrorState state, SyncStatus syncStatus);

    /**
     * Workspaces with at least one ENABLED collection still PENDING — the catch-up tick's fan-out.
     * Native + unscoped: runs inside a {@code @WorkspaceAgnostic} scheduler before any tenant is bound.
     */
    @Query(
            value = "SELECT DISTINCT workspace_id FROM outline_collection "
                    + "WHERE state = 'ENABLED' AND sync_status = 'PENDING'",
            nativeQuery = true)
    List<Long> findDistinctWorkspaceIdsWithPendingSync();
}
