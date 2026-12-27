package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface RepositoryToMonitorRepository extends JpaRepository<RepositoryToMonitor, Long> {

    @WorkspaceAgnostic(
            "Bounded by the monitored repositories: one row with the proof of each, for the instance-wide operator gauges,"
                    + " which expose only counts and the longest wait")
    @NativeQuery("""
            SELECT w.status, w.account_login, m.name_with_owner, proof.visibility_class, proof.proof_state,
                proof.proof_reason, proof.proof_changed_at, proof.readers_synced_at
            FROM repository_to_monitor m
            JOIN repository_proof proof ON proof.monitor_id = m.id
            JOIN workspace w ON w.id = m.workspace_id
            """)
    List<MonitoredReadersProof> findReadersProofs();

    /**
     * Writes the proofs of this workspace as they count now. The proof of an earlier access ends, and its reader rows
     * go with it. A proof of the current access stays, so a repeated or late call changes nothing.
     */
    @Query(value = "SELECT public.settle_repository_proofs(:workspaceId, NULL)", nativeQuery = true)
    int settleProofs(@Param("workspaceId") long workspaceId);

    /** Whether this monitor of the workspace has no complete listing of its readers since {@code renewBefore}. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM repository_proof proof
                WHERE proof.workspace_id = :workspaceId AND proof.monitor_id = :monitorId
                  AND (proof.visibility_class = 'RESTRICTED' AND proof.proof_state = 'PROVEN'
                      AND proof.readers_synced_at >= :renewBefore) IS NOT TRUE)
            """, nativeQuery = true)
    boolean readersListingDue(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("renewBefore") Instant renewBefore);

    boolean existsByWorkspaceIdAndNameWithOwner(Long workspaceId, String nameWithOwner);

    Optional<RepositoryToMonitor> findByWorkspaceIdAndNameWithOwner(Long workspaceId, String nameWithOwner);

    List<RepositoryToMonitor> findByWorkspaceId(Long workspaceId);

    // Lock before dirtying any row. Hibernate flushes in primary key order, which can oppose the
    // native id order of connection changes, reader removal and manual rechecks.
    @Query(value = """
        SELECT m.* FROM repository_to_monitor m
        WHERE m.workspace_id = :workspaceId AND m.id IN (:ids)
        ORDER BY m.native_id, m.id FOR NO KEY UPDATE
        """, nativeQuery = true)
    List<RepositoryToMonitor> lockForGeneratedPaths(Long workspaceId, Set<Long> ids);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Keyed by the sync target id of the sync run that records its own error")
    @Query("UPDATE RepositoryToMonitor m SET m.recentSyncError = :error WHERE m.id = :id")
    int updateRecentSyncError(@Param("id") Long id, @Param("error") @Nullable String error);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Keyed by the sync target id of the sync run that records its own error")
    @Query("UPDATE RepositoryToMonitor m SET m.historicalBackfillSyncError = :error WHERE m.id =" + " :id")
    int updateHistoricalBackfillSyncError(@Param("id") Long id, @Param("error") @Nullable String error);

    @Modifying
    @Transactional
    @Query("UPDATE RepositoryToMonitor m SET m.unavailableRetryAt = :reservedUntil WHERE"
            + " m.workspace.id = :workspaceId AND m.id = :id AND m.unavailableSince IS NOT NULL"
            + " AND (m.unavailableRetryAt IS NULL OR m.unavailableRetryAt <= :now)")
    int reserveUnavailableRecheck(Long workspaceId, Long id, Instant now, Instant reservedUntil);

    // Follow the monitor lock order of connection changes and reader removals. Only the retry time changes,
    // so NO KEY UPDATE lets review scope inserts take KEY SHARE for their foreign keys in any order.
    @Modifying
    @Transactional
    @Query(value = """
        WITH locked AS MATERIALIZED (
            SELECT id FROM repository_to_monitor
            WHERE workspace_id = :workspaceId AND unavailable_since IS NOT NULL
            ORDER BY native_id, id FOR NO KEY UPDATE
        )
        UPDATE repository_to_monitor SET unavailable_retry_at = NULL
        WHERE workspace_id = :workspaceId AND id IN (SELECT id FROM locked)
        """, nativeQuery = true)
    int recheckUnavailable(Long workspaceId);

    @Modifying
    @Transactional
    @Query("UPDATE RepositoryToMonitor m SET m.unavailableRetryAt = NULL "
            + "WHERE m.workspace.id = :workspaceId AND m.id = :id")
    int retryUnavailable(Long workspaceId, Long id);

    boolean existsByWorkspaceIdAndIdAndUnavailableSinceIsNotNull(Long workspaceId, Long id);

    @WorkspaceAgnostic("The receiver fans out a verified event to each workspace that monitors its repository")
    @Query("SELECT m.workspace.id FROM RepositoryToMonitor m WHERE m.nameWithOwner = :nameWithOwner"
            + " ORDER BY m.workspace.id")
    List<Long> findWorkspaceIdsByNameWithOwner(@Param("nameWithOwner") String nameWithOwner);

    /** Resolve monitors by provider-stable id across workspaces; a renamed path cannot serve as the lookup key. */
    @WorkspaceAgnostic(
            "A provider event and the commit link correction reach every workspace that monitors a repository, by its"
                    + " provider-stable id")
    @Query(
            value = "SELECT rtm.* FROM repository_to_monitor rtm WHERE rtm.native_id IN (:nativeIds)"
                    + " AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_SOURCE_PROVIDER,
            nativeQuery = true)
    List<RepositoryToMonitor> findByNativeIdsOnSourceProvider(
            @Param("nativeIds") Collection<Long> nativeIds, @Param("providerId") Long providerId);

    /** The workspaces with a proof that this repository is public, in id order. */
    @WorkspaceAgnostic("One provider-wide observation can end the public access of several workspaces")
    @Query(value = """
            SELECT DISTINCT monitor.workspace_id FROM (
                SELECT rtm.workspace_id, rtm.native_id, source.provider_id FROM repository_to_monitor rtm
                JOIN workspace_source_provider source ON source.workspace_id = rtm.workspace_id
                JOIN repository_proof proof ON proof.monitor_id = rtm.id
                WHERE proof.public_observation_at IS NOT NULL) monitor
            WHERE monitor.native_id = :nativeId AND monitor.provider_id = :providerId
            ORDER BY monitor.workspace_id
            """, nativeQuery = true)
    List<Long> findWorkspaceIdsWithPublicProof(@Param("providerId") Long providerId, @Param("nativeId") Long nativeId);

    /**
     * A stored id is foreign only with a verified own-provider replacement and no own-provider
     * owner of the old id.
     */
    @WorkspaceAgnostic("Keyed by a monitor id that the caller already holds from its own workspace")
    @Query(
            value = """
                    SELECT EXISTS (SELECT 1 FROM repository_to_monitor rtm JOIN repository r ON r.native_id = :resolvedNativeId
                                   WHERE rtm.id = :monitorId AND
                    """
                    + MonitoredRepositoryScope.NATIVE_RTM_SOURCE_OF_R
                    + """
                    ) AND EXISTS (SELECT 1 FROM repository_to_monitor rtm JOIN repository r
                                   ON r.name_with_owner = rtm.name_with_owner AND r.native_id = rtm.native_id
                                   WHERE rtm.id = :monitorId AND NOT
                    """
                    + MonitoredRepositoryScope.NATIVE_RTM_SOURCE_OF_R
                    + """
                    ) AND NOT EXISTS (SELECT 1 FROM repository_to_monitor rtm JOIN repository r ON r.native_id = rtm.native_id
                                   WHERE rtm.id = :monitorId AND
                    """
                    + MonitoredRepositoryScope.NATIVE_RTM_SOURCE_OF_R
                    + """
                    )
                    """,
            nativeQuery = true)
    boolean monitorHoldsAnotherInstancesId(
            @Param("monitorId") Long monitorId, @Param("resolvedNativeId") Long resolvedNativeId);

    /** Exact mirrored repository ids covered by one workspace, before its monitors are removed. */
    @Query(
            value = "SELECT DISTINCT r.id FROM repository_to_monitor rtm JOIN repository r ON"
                    + " r.name_with_owner = rtm.name_with_owner WHERE rtm.workspace_id ="
                    + " :workspaceId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<Long> findSourceRepositoryIds(@Param("workspaceId") Long workspaceId);

    /** This workspace's monitors of the exact source repository. */
    @Query(
            value = "SELECT rtm.* FROM repository_to_monitor rtm JOIN repository r ON"
                    + " r.name_with_owner = rtm.name_with_owner WHERE r.id = :repositoryId"
                    + " AND rtm.workspace_id = :workspaceId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<RepositoryToMonitor> findByWorkspaceIdAndSourceRepositoryId(
            @Param("workspaceId") Long workspaceId, @Param("repositoryId") Long repositoryId);

    /** Exact mirrored repository ids covered by the monitor being removed. */
    @WorkspaceAgnostic("Keyed by a monitor id that the caller already holds from its own workspace")
    @Query(
            value = "SELECT r.id FROM repository_to_monitor rtm JOIN repository r ON"
                    + " r.name_with_owner = rtm.name_with_owner WHERE rtm.id = :monitorId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<Long> findSourceRepositoryIdsOfMonitor(@Param("monitorId") Long monitorId);

    /** A removal must also reach the mirror when the monitor and mirror disagree after a rename. */
    @WorkspaceAgnostic("Keyed by the monitor being removed, restricted to its provider and native repository id")
    @Query(
            value = "SELECT r.id FROM repository_to_monitor rtm JOIN repository r ON"
                    + " r.native_id = rtm.native_id WHERE rtm.id = :monitorId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<Long> findSourceRepositoryIdsForRemoval(@Param("monitorId") Long monitorId);

    /**
     * Remaining monitors of this exact source repository, also under a path that the mirror does not have yet: a
     * project can move before its row records the move. A foreign same-named repository does not count.
     */
    @WorkspaceAgnostic("A shared mirror repository is deleted only when no workspace monitors it, so the deletion"
            + " counts the monitors of every workspace")
    @Query(
            value = "SELECT COUNT(*) FROM repository_to_monitor rtm JOIN repository r ON"
                    + " r.native_id = rtm.native_id WHERE r.id = :repositoryId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    long countForRepository(@Param("repositoryId") Long repositoryId);

    /** Every workspace with a monitor of this id, at any provider: a monitor of a disconnected workspace names none. */
    @WorkspaceAgnostic("An instance-wide exclusion finds the workspaces to ask again, each under its own lock")
    @Query("SELECT m.workspace.id FROM RepositoryToMonitor m WHERE m.nativeId = :nativeId ORDER BY m.workspace.id")
    List<Long> findWorkspaceIdsByNativeId(@Param("nativeId") long nativeId);

    /** One workspace's monitors of the repository with the given provider-stable id. */
    List<RepositoryToMonitor> findByWorkspaceIdAndNativeId(Long workspaceId, Long nativeId);

    /** The workspace's monitor of the repository with the given provider-stable id; a workspace holds at most one. */
    Optional<RepositoryToMonitor> findOneByWorkspaceIdAndNativeId(Long workspaceId, Long nativeId);

    boolean existsByWorkspaceIdAndNativeIdAndIdNot(Long workspaceId, Long nativeId, Long id);

    boolean existsByWorkspaceIdAndNameWithOwnerAndIdNot(Long workspaceId, String nameWithOwner, Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE repository_to_monitor SET
            backfill_repair_provider_count=:providerCount,
            issue_backfill_high_water_mark=NULL, issue_backfill_checkpoint=NULL, issue_sync_cursor=NULL,
            pull_request_backfill_high_water_mark=NULL, pull_request_backfill_checkpoint=NULL,
            pull_request_sync_cursor=NULL, historical_backfill_sync_error=NULL
        WHERE workspace_id=:workspaceId AND id=:syncTargetId
          AND pull_request_backfill_high_water_mark IS NOT NULL
          AND (pull_request_backfill_high_water_mark=0 OR pull_request_backfill_checkpoint<=0)
          AND (:repairIncompleteCoverage OR backfill_repair_provider_count IS NULL OR :storedCount>=backfill_repair_provider_count)
        """, nativeQuery = true)
    int restartCompletedBackfill(
            @Param("workspaceId") long workspaceId,
            @Param("syncTargetId") long syncTargetId,
            @Param("providerCount") int providerCount,
            @Param("storedCount") long storedCount,
            @Param("repairIncompleteCoverage") boolean repairIncompleteCoverage);

    /** Whether this monitor confirmed its repository public recently ({@link PublicRepositoryVisibility}). */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM repository_to_monitor m WHERE m.workspace_id = :workspaceId"
                    + " AND m.id = :monitorId AND " + PublicRepositoryVisibility.MONITOR + ")",
            nativeQuery = true)
    boolean confirmedPublic(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("visibilityMaxAgeSeconds") double visibilityMaxAgeSeconds);

    interface AvailableMonitorRow {
        long getId();

        long getNativeId();

        boolean getConfirmedPublic();
    }

    /** The workspace's available monitors, with whether each confirmed its repository public recently. */
    @Query(
            value = "SELECT m.id AS \"id\", m.native_id AS \"nativeId\", coalesce(("
                    + PublicRepositoryVisibility.MONITOR
                    + "), false) AS \"confirmedPublic\" FROM repository_to_monitor m"
                    + " WHERE m.workspace_id = :workspaceId AND m.unavailable_since IS NULL",
            nativeQuery = true)
    List<AvailableMonitorRow> findAvailable(
            @Param("workspaceId") long workspaceId, @Param("visibilityMaxAgeSeconds") double visibilityMaxAgeSeconds);
}
