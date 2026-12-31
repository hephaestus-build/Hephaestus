package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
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
public interface ConnectedRepositoryRepository extends JpaRepository<ConnectedRepository, Long> {

    @WorkspaceAgnostic(
            "Bounded by the monitored repositories: one row with the proof of each, for the instance-wide operator gauges,"
                    + " which expose only counts and the longest wait")
    @NativeQuery("""
            SELECT m.workspace_id, m.connection_id, m.name_with_owner, proof.visibility_class, proof.proof_state,
                proof.proof_reason, proof.proof_changed_at, proof.readers_synced_at
            FROM github.connected_repository m
            JOIN github.repository_proof proof ON proof.monitor_id = m.id
            """)
    List<MonitoredReadersProof> findReadersProofs();

    /**
     * Writes the proofs of this workspace as they count now. The proof of an earlier access ends, and its reader rows
     * go with it. A proof of the current access stays, so a repeated or late call changes nothing.
     */
    @Query(value = "SELECT github.settle_repository_proofs(:workspaceId, NULL, :connectionId)", nativeQuery = true)
    int settleProofs(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** Whether this monitor of the workspace has no complete listing of its readers since {@code renewBefore}. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM github.repository_proof proof
                WHERE proof.workspace_id = :workspaceId AND proof.monitor_id = :monitorId
                  AND (proof.visibility_class = 'RESTRICTED' AND proof.proof_state = 'PROVEN'
                      AND proof.readers_synced_at >= :renewBefore) IS NOT TRUE)
            """, nativeQuery = true)
    boolean readersListingDue(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("renewBefore") Instant renewBefore);

    /** One connection to a repository that at least two active connections of the workspace reach. */
    interface SharedRow {
        long getRepositoryId();

        String getNameWithOwner();

        long getConnectionId();

        boolean getChosen();
    }

    /** The first row of each repository is the connection that reviews and writes there. */
    @NativeQuery("""
            SELECT * FROM (
                SELECT r.id AS repository_id, r.name_with_owner, m.connection_id, m.chosen_to_act AS chosen,
                    count(*) OVER (PARTITION BY r.id) AS connections
                FROM github.connected_repository m
                JOIN workspace_source_provider s USING (workspace_id,connection_id,provider_id)
                JOIN github.repository r ON r.provider_id=m.provider_id AND r.native_id=m.native_id
                WHERE m.workspace_id=:workspaceId
            ) reached WHERE connections > 1
            ORDER BY name_with_owner, repository_id, chosen DESC, connection_id
            """)
    List<SharedRow> findShared(long workspaceId);

    /** Also clears the choice of a connection that ended. */
    @Modifying
    @NativeQuery("""
            UPDATE github.connected_repository m SET chosen_to_act=false FROM github.repository r
            WHERE m.workspace_id=:workspaceId AND r.id=:repositoryId
                AND m.provider_id=r.provider_id AND m.native_id=r.native_id AND m.chosen_to_act
            """)
    int clearChosenToAct(long workspaceId, long repositoryId);

    @Modifying
    @NativeQuery("""
            UPDATE github.connected_repository m SET chosen_to_act=true FROM github.repository r
            WHERE m.workspace_id=:workspaceId AND m.connection_id=:connectionId AND r.id=:repositoryId
                AND m.provider_id=r.provider_id AND m.native_id=r.native_id
            """)
    int chooseToAct(long workspaceId, long repositoryId, long connectionId);

    boolean existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
            Long workspaceId, Long connectionId, String nameWithOwner);

    boolean existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCaseAndIdNot(
            Long workspaceId, Long connectionId, String nameWithOwner, Long id);

    Optional<ConnectedRepository> findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
            Long workspaceId, Long connectionId, String nameWithOwner);

    Optional<ConnectedRepository> findByIdAndWorkspaceId(Long id, Long workspaceId);

    List<ConnectedRepository> findByWorkspaceId(Long workspaceId);

    List<ConnectedRepository> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    @Query(value = """
            SELECT m.* FROM github.connected_repository m JOIN workspace_source_provider s USING (workspace_id,connection_id,provider_id)
            WHERE m.workspace_id=:workspaceId AND m.connection_id=:connectionId
            """, nativeQuery = true)
    List<ConnectedRepository> findActiveMonitors(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    // Lock before dirtying any row. Hibernate flushes in primary key order, which can oppose the
    // native id order of connection changes, reader removal and manual rechecks.
    @Query(value = """
        SELECT m.* FROM github.connected_repository m
        WHERE m.workspace_id = :workspaceId AND m.id IN (:ids)
        ORDER BY m.native_id, m.id FOR NO KEY UPDATE
        """, nativeQuery = true)
    List<ConnectedRepository> lockForGeneratedPaths(Long workspaceId, Set<Long> ids);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Keyed by the sync target id of the sync run that records its own error")
    @Query("UPDATE ConnectedRepository m SET m.recentSyncError = :error WHERE m.id = :id")
    int updateRecentSyncError(@Param("id") Long id, @Param("error") @Nullable String error);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Keyed by the sync target id of the sync run that records its own error")
    @Query("UPDATE ConnectedRepository m SET m.historicalBackfillSyncError = :error WHERE m.id =" + " :id")
    int updateHistoricalBackfillSyncError(@Param("id") Long id, @Param("error") @Nullable String error);

    @Modifying
    @Transactional
    @Query("UPDATE ConnectedRepository m SET m.unavailableRetryAt = :reservedUntil WHERE"
            + " m.workspaceId = :workspaceId AND m.id = :id AND m.unavailableSince IS NOT NULL"
            + " AND (m.unavailableRetryAt IS NULL OR m.unavailableRetryAt <= :now)")
    int reserveUnavailableRecheck(Long workspaceId, Long id, Instant now, Instant reservedUntil);

    // Follow the monitor lock order of connection changes and reader removals. Only the retry time changes,
    // so NO KEY UPDATE lets review scope inserts take KEY SHARE for their foreign keys in any order.
    @Modifying
    @Transactional
    @Query(value = """
        WITH locked AS MATERIALIZED (
            SELECT id FROM github.connected_repository
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND unavailable_since IS NOT NULL
            ORDER BY native_id, id FOR NO KEY UPDATE
        )
        UPDATE github.connected_repository SET unavailable_retry_at = NULL
        WHERE workspace_id = :workspaceId AND id IN (SELECT id FROM locked)
        """, nativeQuery = true)
    int recheckUnavailable(Long workspaceId, long connectionId);

    @Modifying
    @Transactional
    @Query("UPDATE ConnectedRepository m SET m.unavailableRetryAt = NULL "
            + "WHERE m.workspaceId = :workspaceId AND m.id = :id")
    int retryUnavailable(Long workspaceId, Long id);

    boolean existsByWorkspaceIdAndIdAndUnavailableSinceIsNotNull(Long workspaceId, Long id);

    @WorkspaceAgnostic("The receiver fans out a verified event to each workspace that monitors its repository")
    @NativeQuery("""
            SELECT DISTINCT m.workspace_id FROM github.connected_repository m
            JOIN workspace_source_provider s USING (workspace_id,connection_id,provider_id)
            WHERE m.name_with_owner=:nameWithOwner ORDER BY m.workspace_id
            """)
    List<Long> findWorkspaceIdsByNameWithOwner(@Param("nameWithOwner") String nameWithOwner);

    /** Resolve monitors by provider-stable id across workspaces; a renamed path cannot serve as the lookup key. */
    @WorkspaceAgnostic(
            "A provider event and the commit link correction reach every workspace that monitors a repository, by its"
                    + " provider-stable id")
    @Query(value = """
            SELECT rtm.* FROM github.connected_repository rtm
            JOIN workspace_source_provider source ON rtm.workspace_id = source.workspace_id
                AND rtm.connection_id = source.connection_id AND rtm.provider_id = source.provider_id
            WHERE source.provider_id = :providerId AND rtm.native_id IN (:nativeIds)
            """, nativeQuery = true)
    List<ConnectedRepository> findByNativeIdsOnSourceProvider(
            @Param("nativeIds") Collection<Long> nativeIds, @Param("providerId") Long providerId);

    /** The workspaces with a proof that this repository is public, in id order. */
    @WorkspaceAgnostic("One provider-wide observation can end the public access of several workspaces")
    @Query(value = """
            SELECT DISTINCT monitor.workspace_id FROM (
                SELECT rtm.workspace_id, rtm.native_id, source.provider_id FROM github.connected_repository rtm
                JOIN workspace_source_provider source ON source.workspace_id = rtm.workspace_id AND source.connection_id = rtm.connection_id
                    AND source.provider_id = rtm.provider_id
                JOIN github.repository_proof proof ON proof.monitor_id = rtm.id
                WHERE proof.public_observation_at IS NOT NULL) monitor
            WHERE monitor.native_id = :nativeId AND monitor.provider_id = :providerId
            ORDER BY monitor.workspace_id
            """, nativeQuery = true)
    List<Long> findWorkspaceIdsWithPublicProof(@Param("providerId") Long providerId, @Param("nativeId") Long nativeId);

    /** A null connection selects the whole workspace. A move can reach the monitor or the mirror first. */
    @Query(value = """
            SELECT DISTINCT r.id FROM github.connected_repository m JOIN github.repository r
              ON r.provider_id = m.provider_id AND r.native_id = m.native_id
            WHERE m.workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR m.connection_id = :connectionId)
            """, nativeQuery = true)
    List<Long> findSourceRepositoryIdsForRemoval(long workspaceId, @Nullable Long connectionId);

    /** This workspace's monitors of the exact source repository. */
    @Query(
            value = "SELECT rtm.* FROM github.connected_repository rtm JOIN github.repository r ON"
                    + " r.name_with_owner = rtm.name_with_owner WHERE r.id = :repositoryId"
                    + " AND rtm.workspace_id = :workspaceId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<ConnectedRepository> findByWorkspaceIdAndSourceRepositoryId(
            @Param("workspaceId") Long workspaceId, @Param("repositoryId") Long repositoryId);

    /** Exact mirrored repository ids covered by the monitor being removed. */
    @WorkspaceAgnostic("Keyed by a monitor id that the caller already holds from its own workspace")
    @Query(
            value = "SELECT r.id FROM github.connected_repository rtm JOIN github.repository r ON"
                    + " r.name_with_owner = rtm.name_with_owner WHERE rtm.id = :monitorId AND "
                    + MonitoredRepositoryScope.NATIVE_RTM_R,
            nativeQuery = true)
    List<Long> findSourceRepositoryIdsOfMonitor(@Param("monitorId") Long monitorId);

    /** A removal must also reach the mirror when the monitor and mirror disagree after a rename. */
    @WorkspaceAgnostic("Keyed by the monitor being removed, restricted to its provider and native repository id")
    @Query(
            value = "SELECT r.id FROM github.connected_repository rtm JOIN github.repository r ON "
                    + MonitoredRepositoryScope.RETAINED_RTM_R + " WHERE rtm.id = :monitorId",
            nativeQuery = true)
    List<Long> findSourceRepositoryIdsForRemoval(@Param("monitorId") Long monitorId);

    /**
     * Remaining monitors of this exact source repository, also under a path that the mirror does not have yet: a
     * project can move before its row records the move. A foreign same-named repository does not count.
     */
    @WorkspaceAgnostic("A shared mirror repository is deleted only when no workspace monitors it, so the deletion"
            + " counts the monitors of every workspace")
    @Query(
            value = "SELECT COUNT(*) FROM github.connected_repository rtm JOIN github.repository r ON "
                    + MonitoredRepositoryScope.RETAINED_RTM_R + " WHERE r.id = :repositoryId",
            nativeQuery = true)
    long countForRepository(@Param("repositoryId") Long repositoryId);

    /** Includes retained monitors after a disconnect. Only the provider that issued the ID counts. */
    @WorkspaceAgnostic("An instance-wide exclusion finds the workspaces to ask again, each under its own lock")
    @Query(value = """
            SELECT DISTINCT m.workspace_id FROM github.connected_repository m
            WHERE m.provider_id = :providerId AND m.native_id = :nativeId
            ORDER BY m.workspace_id
            """, nativeQuery = true)
    List<Long> findWorkspaceIdsByProviderIdAndNativeId(long providerId, long nativeId);

    /** One workspace's monitors of the repository with the given provider-stable id. */
    List<ConnectedRepository> findByWorkspaceIdAndConnectionIdAndNativeId(
            Long workspaceId, Long connectionId, Long nativeId);

    /** One connection can follow the repository only once. */
    Optional<ConnectedRepository> findOneByWorkspaceIdAndConnectionIdAndNativeId(
            Long workspaceId, Long connectionId, Long nativeId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE github.connected_repository SET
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

    interface AvailableRow {
        long getId();

        long getNativeId();

        boolean getConfirmedPublic();

        long getConnectionId();

        long getGeneration();

        @Nullable
        Instant getPublicAt();

        @Nullable
        Instant getReadersAt();
    }

    /**
     * The workspace's available repositories, with whether each was confirmed public within the maximum age of
     * {@link de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility}.
     */
    @NativeQuery("""
            SELECT m.id, m.native_id AS "nativeId", m.connection_id AS "connectionId", m.proof_generation AS generation,
                m.repository_visibility_confirmed_at AS "publicAt", m.readers_synced_at AS "readersAt",
                coalesce(m.repository_visibility_confirmed_at = m.public_observation_at
                    AND m.repository_visibility_confirmed_at > statement_timestamp() - make_interval(secs => :maxAgeSeconds)
                    AND m.repository_visibility_confirmed_at <= statement_timestamp(), false) AS "confirmedPublic"
            FROM github.connected_repository m
            JOIN github.repository_proof proof ON proof.monitor_id = m.id AND proof.workspace_id = m.workspace_id
            WHERE m.workspace_id = :workspaceId AND m.unavailable_since IS NULL AND proof.is_current
            """)
    List<AvailableRow> findAvailable(long workspaceId, double maxAgeSeconds);
}
