package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import java.time.Instant;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The writes of a sync that one statement must decide. {@link ConnectedProjectSync} is the only caller. */
@Transactional(readOnly = true)
interface ConnectedProjectSyncQueries extends Repository<ConnectedProject, Long> {
    @Query("""
            SELECT count(c) > 0 FROM ConnectedProject c
            WHERE c.workspaceId = :workspaceId AND c.id = :id AND c.unavailableSince IS NOT NULL
            """)
    boolean isUnavailable(@Param("workspaceId") long workspaceId, @Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
            UPDATE ConnectedProject c SET c.unavailableRetryAt = :reservedUntil
            WHERE c.workspaceId = :workspaceId AND c.id = :id AND c.unavailableSince IS NOT NULL
              AND (c.unavailableRetryAt IS NULL OR c.unavailableRetryAt <= :now)
            """)
    int reserveCheck(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("now") Instant now,
            @Param("reservedUntil") Instant reservedUntil);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            "UPDATE ConnectedProject c SET c.unavailableRetryAt = NULL WHERE c.workspaceId = :workspaceId AND c.id = :id")
    void checkAgain(@Param("workspaceId") long workspaceId, @Param("id") long id);

    // Follow the lock order of connection changes and reader removals. Only the time of the check changes, so NO KEY
    // UPDATE lets review scope inserts take KEY SHARE for their foreign keys in any order.
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            WITH locked AS MATERIALIZED (
                SELECT id FROM gitlab.connected_project
                WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND unavailable_since IS NOT NULL
                ORDER BY native_id, id FOR NO KEY UPDATE)
            UPDATE gitlab.connected_project SET unavailable_retry_at = NULL
            WHERE workspace_id = :workspaceId AND id IN (SELECT id FROM locked)
            """)
    void checkAllAgain(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @NativeQuery("""
            UPDATE gitlab.connected_project SET
                backfill_repair_provider_count = :providerCount,
                issue_backfill_high_water_mark = NULL, issue_backfill_checkpoint = NULL, issue_sync_cursor = NULL,
                merge_request_backfill_high_water_mark = NULL, merge_request_backfill_checkpoint = NULL,
                merge_request_sync_cursor = NULL, historical_backfill_sync_error = NULL
            WHERE workspace_id = :workspaceId AND id = :id
              AND merge_request_backfill_high_water_mark IS NOT NULL
              AND (merge_request_backfill_high_water_mark = 0 OR merge_request_backfill_checkpoint <= 0)
              AND (:incompleteCoverage OR backfill_repair_provider_count IS NULL
                  OR :storedCount >= backfill_repair_provider_count)
            """)
    int restartBackfill(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("providerCount") int providerCount,
            @Param("storedCount") long storedCount,
            @Param("incompleteCoverage") boolean incompleteCoverage);

    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM gitlab.project_proof proof
                WHERE proof.workspace_id = :workspaceId AND proof.monitor_id = :id
                  AND (proof.visibility_class = 'RESTRICTED' AND proof.proof_state = 'PROVEN'
                      AND proof.readers_synced_at >= :renewBefore) IS NOT TRUE)
            """)
    boolean listingDue(
            @Param("workspaceId") long workspaceId, @Param("id") long id, @Param("renewBefore") Instant renewBefore);

    @NativeQuery("""
            SELECT gitlab.store_project_readers(:workspaceId, CAST(:#{#read.credential()?.connectionId()} AS bigint),
                :#{#read.serverId()}, :#{#read.repositoryNativeId()}, :#{#read.syncTargetId()}, :#{#read.generation()},
                CAST(:#{#read.requestedAt()} AS timestamptz), :outcome, CAST(:readers AS bigint[]))
            """)
    boolean storeReaders(
            @Param("workspaceId") long workspaceId,
            @Param("read") ReadersRead read,
            @Param("outcome") String outcome,
            @Param("readers") Long[] readers);
}
