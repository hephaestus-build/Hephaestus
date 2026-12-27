package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewProgress;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface ReviewProgressRepository extends Repository<ReviewProgress, ReviewProgress.Key> {
    @Query("SELECT p.revision FROM ReviewProgress p WHERE p.workspaceId = :workspaceId AND p.reviewId = :reviewId")
    Optional<Long> findRevision(long workspaceId, UUID reviewId);
}
