package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.checks.SealedFeedbackMode;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Transactional(readOnly = true)
public interface ReviewPracticeRepository extends JpaRepository<ReviewPractice, ReviewPractice.Id> {
    Optional<ReviewPractice> findByWorkspaceIdAndReviewIdAndPracticeId(
            long workspaceId, UUID reviewId, long practiceId);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdAndPracticeIdIn(
            long workspaceId, UUID reviewId, Collection<Long> practiceIds);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(long workspaceId, UUID reviewId);

    List<ReviewPractice> findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(
            long workspaceId, Collection<UUID> reviewIds);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.checks.SealedFeedbackMode(p.reviewId, p.practiceId,"
            + " p.sealedFeedbackMode) FROM ReviewPractice p WHERE p.workspaceId = :workspaceId AND p.reviewId IN"
            + " :reviewIds AND p.sealedFeedbackMode IS NOT NULL")
    List<SealedFeedbackMode> findSealedFeedbackModes(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ReviewPractice p WHERE p.workspaceId = :workspaceId AND p.reviewId = :reviewId ORDER BY"
            + " p.practiceId")
    List<ReviewPractice> lockAssignments(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    interface Coverage {
        UUID getCheckId();

        long getPracticeId();

        JsonNode getClosure();
    }

    @Query("""
        SELECT t.checkId as checkId,t.practiceId as practiceId,t.closure as closure
        FROM ReviewTarget t WHERE t.workspaceId=:workspaceId AND t.checkId IN :ids AND t.closure IS NOT NULL
        """)
    List<Coverage> coverage(long workspaceId, Collection<UUID> ids);

    @Query("""
        SELECT t.checkId as checkId,t.practiceId as practiceId,t.closure as closure
        FROM ReviewTarget t WHERE t.workspaceId=:workspaceId AND t.reviewId=:reviewId AND t.closure IS NOT NULL
        """)
    List<Coverage> trialCoverage(long workspaceId, UUID reviewId);
}
