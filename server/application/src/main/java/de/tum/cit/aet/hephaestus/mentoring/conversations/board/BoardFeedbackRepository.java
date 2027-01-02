package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface BoardFeedbackRepository extends Repository<BoardFeedback, UUID> {
    @Query("""
        SELECT f FROM BoardFeedback f
        WHERE f.workspaceId = :workspaceId AND f.boardId = :boardId AND f.reviewId IN (:reviewIds)
        """)
    List<BoardFeedback> findOfReviews(
            @Param("workspaceId") long workspaceId,
            @Param("boardId") long boardId,
            @Param("reviewIds") Collection<UUID> reviewIds);

    /** The sources that each piece rests on, in its order. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardFeedbackRepository$Rested(
            s.feedbackId, s.findingVersionId, s.boardVersionId, s.cited)
        FROM BoardFeedbackSource s
        WHERE s.workspaceId = :workspaceId AND s.feedbackId IN (:feedbackIds)
        ORDER BY s.feedbackId, s.ordinal
        """)
    List<Rested> findSources(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    record Rested(
            UUID feedbackId,
            @Nullable UUID findingVersionId,
            @Nullable UUID boardVersionId,
            boolean cited) {}
}
