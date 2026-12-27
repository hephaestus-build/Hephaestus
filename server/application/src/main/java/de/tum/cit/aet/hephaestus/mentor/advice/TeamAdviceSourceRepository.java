package de.tum.cit.aet.hephaestus.mentor.advice;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The team observations behind each guidance revision, as references. */
@RawObservationAccess
public interface TeamAdviceSourceRepository extends Repository<TeamAdviceSource, UUID> {

    List<TeamAdviceSource> findByWorkspaceIdAndRevisionIdIn(long workspaceId, Collection<UUID> revisionIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.advice.TeamAdviceSourceRepository$DecisionRef(
            d.revisionId, d.decisionId)
        FROM TeamAdviceDecisionSource d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId AND d.revisionId IN :revisionIds
        """)
    List<DecisionRef> findDecisionRefs(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("revisionIds") Collection<UUID> revisionIds);

    record DecisionRef(UUID revisionId, UUID decisionId) {}

    /** The seal of each review that the revision's sources rest on, else its close; null for a review with neither. */
    @Query("""
            SELECT COALESCE(v.sealedAt, v.completedAt) FROM TeamAdviceSource s, Result r, Review v
            WHERE s.workspaceId = :workspaceId AND s.revisionId = :revisionId
              AND r.id = s.resultId AND r.workspaceId = s.workspaceId
              AND v.id = r.reviewId AND v.workspaceId = r.workspaceId
            """)
    List<@Nullable Instant> findReviewSeals(
            @Param("workspaceId") long workspaceId, @Param("revisionId") UUID revisionId);
}
