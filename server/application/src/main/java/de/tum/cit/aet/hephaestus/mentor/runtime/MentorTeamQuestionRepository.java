package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The reads of a member's question in a team review's discussion: which request answers which question, and the
 * review's seal. {@link MentorIntake} writes the question's rows. No statement locks or writes a row.
 */
@WorkspaceAgnostic("Every statement names the team's workspace; row-level security scopes it to the bound team")
public interface MentorTeamQuestionRepository extends Repository<MentorSource, UUID> {
    /** The question that a team's request answers: its review, its asker, its thread and its message. */
    @Query(value = """
            SELECT r.review_id AS review, r.account_id AS asker, CAST(s.container_id AS uuid) AS thread,
                CAST(s.native_message_id AS uuid) AS message
            FROM mentor_request r
            JOIN mentor_source s ON s.id = r.source_id AND s.workspace_id = r.workspace_id AND s.team_id = r.team_id
            WHERE r.workspace_id = :workspace AND r.team_id = :team AND r.owner_kind = 'TEAM' AND r.kind = 'MESSAGE'
                AND s.owner_kind = 'TEAM' AND r.id = :request
            """, nativeQuery = true)
    Optional<Asked> questionOf(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** The team's latest seal of the review: its event's own job and admission. */
    @Query(value = """
            SELECT e.workspace_id AS "workspaceId", e.review_id AS "reviewId", e.job_id AS "jobId",
                e.admission_digest AS "admissionDigest"
            FROM mentor_event e
            WHERE e.workspace_id = :workspace AND e.team_id = :team AND e.owner_kind = 'TEAM'
                AND e.kind = 'REVIEW_SEALED' AND e.review_id = :review
            ORDER BY e.occurred_at DESC, e.id DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<MentorReviewRepository.Sealed> sealedOfReview(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("review") UUID review);

    interface Asked {
        UUID getReview();

        long getAsker();

        UUID getThread();

        UUID getMessage();
    }
}
