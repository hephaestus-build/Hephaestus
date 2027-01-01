package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The feedback rows of one research export. */
@Transactional(readOnly = true)
interface ResearchFeedbackRepository extends Repository<Feedback, UUID> {

    /** At most {@code limit} pieces of feedback for the participants in the window. */
    @Query(value = """
        SELECT f.id FROM feedback f
         WHERE f.workspace_id = :workspaceId AND f.person_account_id = ANY(CAST(:accounts AS bigint[]))
           AND f.created_at >= :from AND f.created_at < :to
         ORDER BY f.id LIMIT :limit
        """, nativeQuery = true)
    List<UUID> idsInWindow(long workspaceId, Long[] accounts, Instant from, Instant to, long limit);

    @Query(value = """
        SELECT f.id, f.review_id AS reviewId, f.item_id AS itemId, f.person_account_id AS developerId, f.destination, f.state, f.stop_reason AS stopReason,
               f.created_at AS createdAt, f.delivered_at AS deliveredAt, f.replaces_id AS replacesId
          FROM feedback f
         WHERE f.workspace_id = :workspaceId AND f.id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<FeedbackRow> feedback(long workspaceId, UUID[] ids);

    @Query(value = """
        SELECT b.feedback_id AS feedbackId, b.check_id AS checkId, b.problem_id AS problemId, b.ordinal FROM text_source b
         WHERE b.workspace_id = :workspaceId AND b.feedback_id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<BasisRow> basis(long workspaceId, UUID[] ids);

    @Query(value = """
        SELECT d.feedback_id AS feedbackId, d.action, d.decided_at AS decidedAt FROM feedback_decision d
         WHERE d.workspace_id = :workspaceId AND d.feedback_id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<DecisionRow> decisions(long workspaceId, UUID[] ids);

    @Query(value = """
        SELECT s.feedback_id AS feedbackId, s.resolution, s.usefulness, s.created_at AS createdAt FROM feedback_response s
         WHERE s.workspace_id = :workspaceId AND s.feedback_id = ANY(CAST(:ids AS uuid[]))
         ORDER BY s.feedback_id, s.created_at, s.id
        """, nativeQuery = true)
    List<ResponseRow> responses(long workspaceId, UUID[] ids);

    interface FeedbackRow {
        UUID getId();

        UUID getReviewId();

        @Nullable
        Long getItemId();

        long getDeveloperId();

        String getDestination();

        String getState();

        @Nullable
        String getStopReason();

        Instant getCreatedAt();

        @Nullable
        Instant getDeliveredAt();

        @Nullable
        UUID getReplacesId();
    }

    interface BasisRow {
        UUID getFeedbackId();

        UUID getCheckId();

        @Nullable
        UUID getProblemId();

        int getOrdinal();
    }

    interface DecisionRow {
        UUID getFeedbackId();

        String getAction();

        Instant getDecidedAt();
    }

    interface ResponseRow {
        UUID getFeedbackId();

        @Nullable
        String getResolution();

        @Nullable
        String getUsefulness();

        Instant getCreatedAt();
    }
}
