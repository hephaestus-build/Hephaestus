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
interface StoppedRepositoryRepository extends JpaRepository<StoppedRepository, StoppedRepository.Id> {
    record StoppedRow(
            long providerId, long nativeId, @Nullable UUID receipt) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.workspace.StoppedRepositoryRepository$StoppedRow(
                s.id.providerId, s.id.nativeId, s.receipt)
            FROM StoppedRepository s WHERE s.id.workspaceId = :workspaceId
            """)
    List<StoppedRow> findStopped(@Param("workspaceId") long workspaceId);

    @Modifying
    @Query(value = """
            INSERT INTO stopped_repository (workspace_id, provider_id, native_id, receipt)
            VALUES (:workspaceId, :providerId, :nativeId, CAST(:receipt AS uuid))
            ON CONFLICT (workspace_id, provider_id, native_id) DO UPDATE SET receipt = EXCLUDED.receipt
            """, nativeQuery = true)
    void stop(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("receipt") @Nullable UUID receipt);

    @Modifying
    @Query("""
            DELETE FROM StoppedRepository s
            WHERE s.id.workspaceId = :workspaceId AND s.id.providerId = :providerId AND s.id.nativeId = :nativeId
            """)
    void include(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId);

    @Modifying
    @Query("DELETE FROM StoppedRepository s WHERE s.id.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
