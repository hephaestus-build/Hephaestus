package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewBatchRepository extends JpaRepository<ReviewBatch, UUID> {
    /** A second creator must see the first receipt or return 409 without waiting for the estimate. */
    @Query(value = """
            SELECT pg_try_advisory_xact_lock(hashtextextended(
                concat('review-batch:', cast(:workspaceId as text), ':', cast(:key as text)), 0))
            """, nativeQuery = true)
    boolean tryLockRequest(@Param("workspaceId") long workspaceId, @Param("key") UUID key);

    Optional<ReviewBatch> findByWorkspaceIdAndRequestKey(long workspaceId, UUID requestKey);

    boolean existsByWorkspaceIdAndScheduleId(long workspaceId, UUID scheduleId);

    Page<ReviewBatch> findByWorkspaceId(long workspaceId, Pageable pageable);

    /** Batches still under way first, then the newest, so that a running batch is never past the first page. */
    @Query("""
            SELECT b FROM ReviewBatch b
            WHERE b.workspaceId = :workspaceId AND (:origin IS NULL OR b.origin = :origin)
            ORDER BY CASE WHEN b.status IN (
                    de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus.AWAITING_CONFIRMATION,
                    de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus.RUNNING,
                    de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus.PAUSED)
                THEN 0 ELSE 1 END, b.createdAt DESC, b.id
            """)
    Page<ReviewBatch> pageOf(
            @Param("workspaceId") long workspaceId,
            @Param("origin") @Nullable ReviewBatchOrigin origin,
            Pageable pageable);

    Optional<ReviewBatch> findByIdAndWorkspaceId(UUID id, long workspaceId);

    List<ReviewBatch> findByWorkspaceIdOrderByCreatedAtDesc(long workspaceId, Pageable pageable);

    boolean existsByWorkspaceIdAndStatusIn(long workspaceId, Collection<ReviewBatchStatus> statuses);

    @WorkspaceAgnostic("The driver rechecks automatic pauses across workspaces")
    List<ReviewBatch> findByStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(
            ReviewBatchStatus status, ReviewBatchPauseReason reason, Pageable pageable);

    @WorkspaceAgnostic("The driver reads active batches across workspaces")
    List<ReviewBatch> findByStatusOrderByUpdatedAtAscIdAsc(ReviewBatchStatus status, Pageable pageable);
}
