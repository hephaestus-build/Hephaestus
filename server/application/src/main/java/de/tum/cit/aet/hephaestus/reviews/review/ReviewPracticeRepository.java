package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceCapture;
import de.tum.cit.aet.hephaestus.reviews.result.SealedFeedbackMode;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewPracticeRepository extends JpaRepository<ReviewPractice, ReviewPractice.Id> {
    Optional<ReviewPractice> findByWorkspaceIdAndReviewIdAndPracticeId(
            long workspaceId, UUID reviewId, long practiceId);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdAndPracticeIdIn(
            long workspaceId, UUID reviewId, Collection<Long> practiceIds);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(long workspaceId, UUID reviewId);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(
            long workspaceId, Collection<UUID> reviewIds);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.result.SealedFeedbackMode(p.reviewId, p.practiceId,"
            + " p.sealedFeedbackMode) FROM ReviewPractice p WHERE p.workspaceId = :workspaceId AND p.reviewId IN"
            + " :reviewIds AND p.sealedFeedbackMode IS NOT NULL")
    List<SealedFeedbackMode> findSealedFeedbackModes(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    /** Records why the seal withheld the feedback of these practices. A reason, once written, stays. */
    @Modifying
    @Query(value = """
        UPDATE review_practice SET feedback_withheld_reason = :reason
        WHERE workspace_id = :workspaceId AND review_id = :reviewId AND practice_id IN (:practiceIds)
          AND feedback_withheld_reason IS NULL
        """, nativeQuery = true)
    int withholdFeedback(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceIds") Collection<Long> practiceIds,
            @Param("reason") String reason);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ReviewPractice p WHERE p.workspaceId = :workspaceId AND p.reviewId = :reviewId ORDER BY"
            + " p.practiceId")
    List<ReviewPractice> lockAssignments(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.result.ResultSourceCapture(
          m.reviewId,m.practiceId,m.itemId,r.kind,r.origin,r.eventId,
          CASE WHEN r.versionKind = de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind.SUBMITTED_VERSION
            THEN r.itemVersion ELSE NULL END,p.captureDecision,m.detail)
        FROM ReviewItem m JOIN ReviewPractice p ON p.workspaceId=m.workspaceId
          AND p.reviewId=m.reviewId AND p.practiceId=m.practiceId
        JOIN Review r ON r.workspaceId=m.workspaceId AND r.id=m.reviewId
        WHERE m.workspaceId=:workspaceId AND array_contains(:reviewIds,m.reviewId)=true AND array_contains(:itemIds,m.itemId)=true
        """)
    List<ResultSourceCapture> sourceCaptures(long workspaceId, UUID[] reviewIds, Long[] itemIds);
}
