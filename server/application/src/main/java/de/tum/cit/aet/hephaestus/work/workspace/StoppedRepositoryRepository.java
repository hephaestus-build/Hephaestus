package de.tum.cit.aet.hephaestus.work.workspace;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** The transaction must have bound the workspace, or row security hides every row and refuses every write. */
@Repository
interface StoppedRepositoryRepository extends JpaRepository<StoppedRepository, Long> {
    record StoppedRow(long nativeId, @Nullable UUID receipt) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.workspace.StoppedRepositoryRepository$StoppedRow(
                s.nativeId, CASE WHEN s.connectionId IS NULL THEN NULL ELSE s.receipt END)
            FROM StoppedRepository s WHERE s.workspaceId = :workspaceId AND s.providerId = :providerId
                AND s.included = false
                AND (s.connectionId = :connectionId OR (s.connectionId IS NULL AND NOT EXISTS (
                    SELECT 1 FROM StoppedRepository choice
                    WHERE choice.workspaceId = s.workspaceId AND choice.providerId = s.providerId
                      AND choice.nativeId = s.nativeId AND choice.connectionId = :connectionId)))
            """)
    List<StoppedRow> findStopped(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("connectionId") long connectionId);

    @Modifying
    @Query(value = """
            INSERT INTO stopped_repository (workspace_id, connection_id, provider_id, native_id, receipt)
            VALUES (:workspaceId, :connectionId, :providerId, :nativeId, CAST(:receipt AS uuid))
            ON CONFLICT (workspace_id, connection_id, provider_id, native_id) DO UPDATE SET receipt = EXCLUDED.receipt, included = false
            """, nativeQuery = true)
    void stop(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("connectionId") long connectionId,
            @Param("nativeId") long nativeId,
            @Param("receipt") @Nullable UUID receipt);

    @Modifying
    @Query("""
            DELETE FROM StoppedRepository s
            WHERE s.workspaceId = :workspaceId AND s.providerId = :providerId
                AND s.connectionId = :connectionId AND s.nativeId = :nativeId
            """)
    void include(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("connectionId") long connectionId,
            @Param("nativeId") long nativeId);

    // A legacy stop still applies to every other possible owner, including a disconnected one.
    @Modifying
    @Query(value = """
            INSERT INTO stopped_repository (workspace_id, connection_id, provider_id, native_id, included)
            SELECT workspace_id, :connectionId, provider_id, native_id, true FROM stopped_repository
            WHERE workspace_id = :workspaceId AND provider_id = :providerId
                AND connection_id IS NULL AND native_id = :nativeId
            """, nativeQuery = true)
    void overrideUnassigned(long workspaceId, long providerId, long connectionId, long nativeId);

    @Modifying
    @Query("DELETE FROM StoppedRepository s WHERE s.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
