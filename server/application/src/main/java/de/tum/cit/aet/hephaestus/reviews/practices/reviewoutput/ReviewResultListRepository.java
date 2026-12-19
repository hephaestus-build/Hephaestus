package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ReviewResultListRepository extends Repository<Result, UUID> {
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.ReviewResultListRepository$MarkTime(
            m.resultId, m.kind, m.createdAt)
        FROM ResultMark m WHERE m.workspaceId = :workspaceId AND m.resultId IN :ids AND m.removedAt IS NULL
        """)
    List<MarkTime> markTimes(long workspaceId, Collection<UUID> ids);

    record MarkTime(UUID resultId, ResultMarkKind kind, Instant createdAt) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.ReviewResultListRepository$ProblemCount(
            p.resultId, COUNT(p))
        FROM Problem p WHERE p.workspaceId = :workspaceId AND p.resultId IN :ids GROUP BY p.resultId
        """)
    List<ProblemCount> problemCounts(long workspaceId, Collection<UUID> ids);

    record ProblemCount(UUID resultId, long count) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.ReviewResultListRepository$ProblemSummary(
            p.resultId, p.id, p.severity, p.summary)
        FROM Problem p WHERE p.workspaceId = :workspaceId AND p.resultId IN :ids
        ORDER BY p.resultId, p.position
        """)
    List<ProblemSummary> problemSummaries(long workspaceId, Collection<UUID> ids);

    record ProblemSummary(UUID resultId, UUID id, Severity severity, String summary) {}

    @Query(value = """
        SELECT b.result_id AS resultId, f.state, COUNT(DISTINCT f.id) AS count
        FROM feedback f JOIN feedback_basis b ON b.feedback_id = f.id AND b.workspace_id = f.workspace_id
        WHERE f.workspace_id = :workspaceId AND b.result_id IN (:ids) AND\s""" + TeamAudience.FEEDBACK_AVAILABLE + """
        GROUP BY b.result_id, f.state
        """, nativeQuery = true)
    List<FeedbackCount> feedbackCounts(long workspaceId, Collection<UUID> ids, String endedReviews);

    interface FeedbackCount {
        UUID getResultId();

        FeedbackState getState();

        long getCount();
    }
}
