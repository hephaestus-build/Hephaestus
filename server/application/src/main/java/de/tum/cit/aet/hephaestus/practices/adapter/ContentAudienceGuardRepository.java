package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The teams that the content audience guard checks, of team reviews only. */
interface ContentAudienceGuardRepository extends Repository<Review, UUID> {
    /** An observation of a team review and its review's team. */
    record TeamObservation(UUID resultId, UUID teamId) {}

    /**
     * The team of a team review; the audience parameter is always {@code TEAM}. An admin's trial of the team's work is
     * no review that the team reads (ADR 0118, amendment of 2026-12-09).
     */
    @Query("""
        SELECT r.audienceTeamId FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.id = :reviewId AND r.audience = :audience
          AND r.audienceTeamId IS NOT NULL
          AND r.origin <> de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin.TRIAL
        """)
    Optional<UUID> findTeamOfReview(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("audience") ReviewAudience audience);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceGuardRepository$TeamObservation(
            s.id, r.audienceTeamId)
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
