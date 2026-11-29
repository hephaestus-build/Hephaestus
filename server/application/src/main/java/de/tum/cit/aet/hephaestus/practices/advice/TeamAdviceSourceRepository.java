package de.tum.cit.aet.hephaestus.practices.advice;

import de.tum.cit.aet.hephaestus.practices.spi.RawObservationAccess;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The team observations behind each guidance revision, as references. */
@RawObservationAccess
public interface TeamAdviceSourceRepository extends JpaRepository<TeamAdviceSource, UUID> {

    List<TeamAdviceSource> findByWorkspaceIdAndRevisionIdOrderByOrdinalAsc(long workspaceId, UUID revisionId);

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
