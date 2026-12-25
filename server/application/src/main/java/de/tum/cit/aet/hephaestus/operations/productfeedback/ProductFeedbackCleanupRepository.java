package de.tum.cit.aet.hephaestus.operations.productfeedback;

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

@WorkspaceAgnostic("GitHub locators left after erasure; instance-wide, with no workspace")
interface ProductFeedbackCleanupRepository extends JpaRepository<ProductFeedbackCleanup, UUID> {
    /** Waiting steps no email has announced yet, locked so that one announce takes each. */
    @Query(
            value = "SELECT id FROM product_feedback_cleanup WHERE manual_since IS NOT NULL AND notified_at IS NULL"
                    + " ORDER BY manual_since FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<UUID> unannounced();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ProductFeedbackCleanup c WHERE c.id = :id")
    Optional<ProductFeedbackCleanup> lock(@Param("id") UUID id);

    @Modifying
    @Query("UPDATE ProductFeedbackCleanup c SET c.notifiedAt = :now WHERE c.id IN :ids")
    void markAnnounced(@Param("ids") List<UUID> ids, @Param("now") Instant now);

    /** The steps that wait for a maintainer, newest first, as Needs action lists them. */
    List<ProductFeedbackCleanup> findTop100ByManualSinceNotNullOrderByManualSinceDesc();

    long countByManualSinceNotNull();

    Optional<ProductFeedbackCleanup> findByIdAndManualSinceNotNull(UUID id);

    List<ProductFeedbackCleanup> findAllByIdInAndManualSinceNotNullOrderByRepositoryAscIssueNumberAsc(List<UUID> ids);

    /** Whether another record names this issue, so a read by marker does not take it for its own. */
    boolean existsByRepositoryIdAndIssueNumberAndIdNot(long repositoryId, long issueNumber, UUID id);

    /** Whether another private record names this marker, so a scrub looks only once for the report's earlier issues. */
    boolean existsByMarkerAndPublicIssueFalseAndIdNot(UUID marker, UUID id);

    /** Whether a record names this marker, so a scrub keeps no second record for one issue. */
    boolean existsByMarker(UUID marker);

    /** Records of public issues that automatic cleanup may still move into the private repository. */
    long countByManualSinceIsNullAndPublicIssueTrue();
}
