package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff.SealedTeamReview;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The sealed review events. Row-level security scopes each statement to the account, the team or the work place bound
 * to the transaction.
 */
interface MentorEventRepository extends Repository<MentorEvent, UUID> {
    /** For a team, the event has no account. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_event (id, owner_kind, team_id, kind, disposition, workspace_id, review_id, job_id,
              admission_digest, occurred_at, received_at)
            VALUES (:id, 'TEAM', :#{#s.teamId()}, 'REVIEW_SEALED', 'PENDING', :#{#s.workspaceId()}, :#{#s.reviewId()},
              :#{#s.jobId()}, :#{#s.admissionDigest()}, :#{#s.sealedAt()}, :receivedAt)
            ON CONFLICT (review_id, workspace_id) DO NOTHING
            """, nativeQuery = true)
    int insertTeamReviewSealed(
            @Param("id") UUID id, @Param("s") SealedTeamReview sealed, @Param("receivedAt") Instant receivedAt);

    /** The review's event, when the bound team owns it for the same job and admission. */
    @Query(value = """
            SELECT CAST(id AS text) FROM mentor_event
            WHERE workspace_id = :#{#s.workspaceId()} AND review_id = :#{#s.reviewId()}
              AND team_id = :#{#s.teamId()} AND job_id = :#{#s.jobId()}
              AND admission_digest = :#{#s.admissionDigest()} AND owner_kind = 'TEAM'
            """, nativeQuery = true)
    Optional<String> findTeamReviewSealed(@Param("s") SealedTeamReview sealed);
}
