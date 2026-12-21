package de.tum.cit.aet.hephaestus.mentor.composition;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompositionRecordRepository extends JpaRepository<CompositionRecord, UUID> {
    Optional<CompositionRecord> findByWorkspaceIdAndJobId(long workspaceId, UUID jobId);

    Optional<CompositionRecord> findFirstByWorkspaceIdAndReviewIdAndPublicReviewAtIsNotNull(
            long workspaceId, UUID reviewId);

    @Query("""
        SELECT r.reviewId AS reviewId, r.publicReviewAt AS acceptedAt FROM CompositionRecord r
        WHERE r.workspaceId = :workspaceId AND r.reviewId IN :reviewIds AND r.publicReviewAt IS NOT NULL
        """)
    List<Acceptance> acceptances(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    interface Acceptance {
        UUID getReviewId();

        Instant getAcceptedAt();
    }
}
