package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface ReviewFeedbackRepository extends Repository<ReviewFeedback, UUID> {
    /** What a record says. */
    interface Outcome {
        String getState();

        @Nullable
        String getReason();

        /** Whether this call wrote it. */
        boolean getChanged();
    }

    /**
     * Writes the record of one audience, or leaves a stronger one: a text replaces a reason, and either replaces an open
     * record. A team's record that has ended never changes. The database function writes under any owner, because the
     * transaction of a person's request cannot also bind the workspace.
     *
     * @param mayCreate without it, only a record that is there can change
     * @return the record as it stands after the call, or null when there is none
     */
    @Query(value = """
        SELECT r.recorded_state AS state, r.recorded_reason AS reason, r.changed AS changed
        FROM public.record_review_feedback(:workspaceId, :reviewId, :audience, CAST(:accountId AS bigint), :state,
          CAST(:reason AS varchar), :mayCreate) r
        """, nativeQuery = true)
    @Nullable
    Outcome write(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("audience") String audience,
            @Param("accountId") @Nullable Long accountId,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("mayCreate") boolean mayCreate);

    /** Whether the review has feedback on the work, in any state. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback t WHERE t.workspace_id = :workspaceId AND t.review_id = :reviewId
          AND t.destination = 'ON_WORK')
        """, nativeQuery = true)
    boolean holdsFeedbackOnWork(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** Workspaces with a person's record that {@link #deleteExpired} may delete. */
    @WorkspaceAgnostic("Retention enumerates the workspaces first; each workspace erases in its own transaction")
    @Query(value = "SELECT w FROM public.workspaces_with_expired_review_feedback(:cutoff) w", nativeQuery = true)
    List<Long> workspacesWithExpired(@Param("cutoff") Instant cutoff);

    /**
     * Deletes the people's records whose last change passed {@code cutoff} and whose feedback is gone. The records of
     * the work and of a team name nobody and go with their review. The caller binds the workspace.
     */
    @Modifying
    @Query(value = """
        DELETE FROM review_feedback f WHERE f.workspace_id = :workspaceId
          AND f.account_id IS NOT NULL AND f.changed_at <= :cutoff AND NOT EXISTS(SELECT 1 FROM feedback t
          WHERE t.workspace_id = f.workspace_id AND t.review_id = f.review_id AND t.person_account_id = f.account_id
          AND t.destination <> 'ON_WORK')
        """, nativeQuery = true)
    int deleteExpired(@Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff);
}
