package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewFeedbackRepository extends Repository<ReviewFeedback, UUID> {

    @Query(value = """
        SELECT EXISTS (SELECT FROM review_feedback WHERE workspace_id=:workspaceId AND review_id=:reviewId
                       AND audience='BOARD' AND state='SILENT')
        """, nativeQuery = true)
    boolean boardWasWithheld(long workspaceId, UUID reviewId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_feedback SET state='SILENT', reason='NOT_WRITTEN', changed_at=clock_timestamp()
        WHERE workspace_id=:workspaceId AND review_id=:reviewId AND state='OPEN'
        """, nativeQuery = true)
    int stopOpenFeedback(long workspaceId, UUID reviewId);

    /** A record and the delivery facts that can supersede it. Never reads the feedback text. */
    interface Fact {
        UUID getReviewId();

        boolean getPersonal();

        @Nullable
        String getRecordState();

        @Nullable
        String getReason();

        @Nullable
        FeedbackState getTextState();

        @Nullable
        FeedbackStopReason getStopReason();

        boolean getPosted();
    }

    @Query(value = """
        SELECT r.review_id AS reviewId, r.audience = 'PERSON' AS personal,
               r.state AS recordState, r.reason AS reason, NULL::varchar AS textState, NULL::varchar AS stopReason, false AS posted
        FROM review_feedback r
        WHERE r.workspace_id = :workspaceId AND r.review_id IN (:reviews)
          AND (r.audience = 'WORK' OR (r.audience = 'PERSON' AND r.account_id = :accountId))
        UNION ALL
        SELECT f.review_id, f.destination <> 'ON_WORK', NULL, NULL, f.state, f.stop_reason,
               f.delivered_at IS NOT NULL OR EXISTS (
                   SELECT FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
                   WHERE c.workspace_id = f.workspace_id
                     AND c.feedback_id = f.id AND COALESCE(cp.posted_at,c.chat_posted_at) IS NOT NULL)
        FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.review_id IN (:reviews)
          AND (f.destination = 'ON_WORK' OR f.person_account_id = :accountId)
          AND\s""" + FeedbackAudience.SHOWN, nativeQuery = true)
    List<Fact> facts(long workspaceId, Collection<UUID> reviews, @Nullable Long accountId);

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
     * record. A board's record that has ended never changes. The database function writes under any owner, because the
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

    /** The reviews whose record of the audience has the state. */
    @Query("""
        SELECT r.reviewId FROM ReviewFeedback r
        WHERE r.workspaceId = :workspaceId AND r.reviewId IN (:reviewIds) AND r.audience = :audience
          AND r.state = :state
        """)
    Set<UUID> findOpen(
            @Param("workspaceId") long workspaceId,
            @Param("reviewIds") Collection<UUID> reviewIds,
            @Param("audience") ReviewFeedbackAudience audience,
            @Param("state") ReviewFeedbackState state);

    @Query("""
        SELECT r.reviewId FROM ReviewFeedback r
        WHERE r.workspaceId = :workspaceId AND r.changedAt < :before
          AND r.audience = de.tum.cit.aet.hephaestus.mentoring.feedback.ReviewFeedbackAudience.BOARD
          AND r.state = de.tum.cit.aet.hephaestus.mentoring.feedback.ReviewFeedbackState.OPEN
        ORDER BY r.changedAt
        """)
    List<UUID> findOpenBoardsBefore(@Param("workspaceId") long workspaceId, @Param("before") Instant before);

    /** The reviews of the item with an open record whose session read that the review ended. The caller binds the workspace. */
    @Query(value = """
        SELECT f.review_id FROM review_feedback f
        JOIN review v ON v.id = f.review_id AND v.workspace_id = f.workspace_id
        JOIN item_news n ON n.item_id = v.item_id AND n.workspace_id = v.workspace_id
          AND n.news_id = 'ended:' || f.review_id
        JOIN session_item_read r ON r.item_id = v.item_id AND r.session = :session AND r.n >= n.n
        WHERE f.workspace_id = :workspaceId AND v.item_id = :itemId AND f.state = 'OPEN' AND f.audience = :audience
          AND f.account_id IS NOT DISTINCT FROM CAST(:accountId AS bigint)
        """, nativeQuery = true)
    List<UUID> findDecided(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("audience") String audience,
            @Param("accountId") @Nullable Long accountId,
            @Param("session") String session);

    /** The one record of the work or of a board. The caller binds the workspace. */
    Optional<ReviewFeedback> findByWorkspaceIdAndReviewIdAndAudience(
            long workspaceId, UUID reviewId, ReviewFeedbackAudience audience);

    /** Workspaces with a person's record that {@link #deleteExpired} may delete. */
    @WorkspaceAgnostic("Retention enumerates the workspaces first; each workspace erases in its own transaction")
    @Query(value = "SELECT w FROM public.workspaces_with_expired_review_feedback(:cutoff) w", nativeQuery = true)
    List<Long> workspacesWithExpired(@Param("cutoff") Instant cutoff);

    /**
     * Deletes the people's records whose last change passed {@code cutoff} and whose feedback is gone. The records of
     * the work and of a board name nobody and go with their review. The caller binds the workspace.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM review_feedback f WHERE f.workspace_id = :workspaceId
          AND f.account_id IS NOT NULL AND f.changed_at <= :cutoff AND NOT EXISTS(SELECT 1 FROM feedback t
          WHERE t.workspace_id = f.workspace_id AND t.review_id = f.review_id AND t.person_account_id = f.account_id
          AND t.destination <> 'ON_WORK')
        """, nativeQuery = true)
    int deleteExpired(@Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff);
}
