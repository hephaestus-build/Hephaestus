package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The seals that the content audience ceiling reads, of team reviews only. */
interface ContentAudienceCeilingRepository extends Repository<Review, UUID> {
    /** The team and the seal and close of a review; the audience parameter is always {@code TEAM}. */
    record TeamReview(
            UUID teamId,
            @Nullable Instant sealedAt,
            @Nullable Instant completedAt) {}

    /** An observation of a team review: its own seal and its review's team. */
    record TeamObservation(UUID resultId, UUID teamId, Instant recordedAt) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceCeilingRepository$TeamReview(
            r.audienceTeamId, r.sealedAt, r.completedAt)
        FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.id = :reviewId AND r.audience = :audience
          AND r.audienceTeamId IS NOT NULL
        """)
    Optional<TeamReview> findTeamReview(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("audience") ReviewAudience audience);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceCeilingRepository$TeamObservation(
            s.id, r.audienceTeamId, s.recordedAt)
        FROM Result s JOIN Review r ON r.id = s.reviewId AND r.workspaceId = s.workspaceId
        WHERE s.workspaceId = :workspaceId AND s.id IN :resultIds AND r.audience = :audience
          AND r.audienceTeamId IS NOT NULL
        """)
    List<TeamObservation> findTeamObservations(
            @Param("workspaceId") long workspaceId,
            @Param("resultIds") Collection<UUID> resultIds,
            @Param("audience") ReviewAudience audience);

    @Query("""
        SELECT s.id FROM Result s JOIN Review r ON r.id = s.reviewId AND r.workspaceId = s.workspaceId
        WHERE s.workspaceId = :workspaceId AND s.id IN :resultIds AND r.audience = :audience
          AND s.developerId = :accountId
        """)
    List<UUID> findTeamObservationsAddressedTo(
            @Param("workspaceId") long workspaceId,
            @Param("resultIds") Collection<UUID> resultIds,
            @Param("accountId") long accountId,
            @Param("audience") ReviewAudience audience);
}
