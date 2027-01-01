package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ResearchDisclosureRepository extends JpaRepository<ResearchDisclosure, UUID> {

    /** Even a workspace with no receipts yet must serialize its first two releases. */
    @Query(value = """
        SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('research-release:' || CAST(:workspaceId AS text), 0))
        """, nativeQuery = true)
    int lockReleases(@Param("workspaceId") long workspaceId);

    /** Half-open UTC windows. Closure deletes the subject links but never frees the days for another release. */
    @Query("""
        SELECT count(d) > 0 FROM ResearchDisclosure d
        WHERE d.workspaceId = :workspaceId AND d.windowFrom < :windowTo AND d.windowTo > :windowFrom
        """)
    boolean overlaps(
            @Param("workspaceId") long workspaceId,
            @Param("windowFrom") Instant windowFrom,
            @Param("windowTo") Instant windowTo);

    @WorkspaceAgnostic("The instance-admin removal manifest spans every workspace's open disclosures")
    @Query("SELECT d FROM ResearchDisclosure d WHERE d.closedAt IS NULL ORDER BY d.createdAt, d.id")
    List<ResearchDisclosure> findOpen();

    record ExportedDays(UUID datasetId, long workspaceId, Instant windowFrom, Instant windowTo) {}

    @WorkspaceAgnostic("The instance admin sees the days that every workspace's exports use up")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureRepository$ExportedDays(
            d.id, d.workspaceId, d.windowFrom, d.windowTo)
        FROM ResearchDisclosure d ORDER BY d.workspaceId, d.windowFrom
        """)
    List<ExportedDays> findExportedDays();

    @WorkspaceAgnostic("Instance-admin removal and closure address a disclosure by its dataset id")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM ResearchDisclosure d WHERE d.id = :id")
    Optional<ResearchDisclosure> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT count(d) > 0 FROM ResearchDisclosure d WHERE d.workspaceId = :workspaceId AND d.closedAt IS NULL")
    boolean hasOpen(@Param("workspaceId") long workspaceId);

    /** Closed headers hold no subject identity; workspace purge is the only thing that removes them. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ResearchDisclosure d WHERE d.workspaceId = :workspaceId AND d.closedAt IS NOT NULL")
    int deleteClosed(@Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "UPDATE research_disclosure SET created_by_account_id = NULL WHERE created_by_account_id = :accountId",
            nativeQuery = true)
    @WorkspaceAgnostic("Account erasure clears the releasing administrator in every workspace")
    int unlinkCreator(@Param("accountId") long accountId);
}
