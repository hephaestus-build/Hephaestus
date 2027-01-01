package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The feedback rows of one research export. */
@Transactional(readOnly = true)
interface ResearchFeedbackRepository extends Repository<FeedbackResponse, UUID> {
    record Shared(
            UUID id, UUID reviewId, long itemId, long developerId, UUID checkId, UUID problemId, Instant deliveredAt) {}

    @Query(value = """
        SELECT DISTINCT ON (f.id) f.id, r.review_id, r.item_id, r.about_account_id, f.check_id, f.problem_id, p.delivered_at
        """ + CheckCommunicationRepository.SHARED + """
         AND p.account_id=r.about_account_id AND p.account_id = ANY(CAST(:accounts AS bigint[]))
         AND p.delivered_at >= :from AND p.delivered_at < :to
         ORDER BY f.id, p.delivered_at DESC LIMIT :limit
        """, nativeQuery = true)
    List<Shared> inWindow(long ws, Long[] accounts, Instant from, Instant to, long limit);

    @Query(value = """
        SELECT s.feedback_id AS feedbackId, s.resolution, s.usefulness, s.created_at AS createdAt FROM feedback_response s
         WHERE s.workspace_id = :workspaceId AND s.feedback_id = ANY(CAST(:ids AS uuid[]))
         ORDER BY s.feedback_id, s.created_at, s.id
        """, nativeQuery = true)
    List<ResponseRow> responses(long workspaceId, UUID[] ids);

    interface ResponseRow {
        UUID getFeedbackId();

        @Nullable
        String getResolution();

        @Nullable
        String getUsefulness();

        Instant getCreatedAt();
    }
}
