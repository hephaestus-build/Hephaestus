package de.tum.cit.aet.hephaestus.mentor.board;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface BoardFeedbackRepository extends Repository<BoardFeedback, UUID> {
    @Query("""
        SELECT f FROM BoardFeedback f
        WHERE f.workspaceId = :workspaceId AND f.boardId = :boardId AND f.reviewId IN (:reviewIds)
        """)
    List<BoardFeedback> findOfReviews(
            @Param("workspaceId") long workspaceId,
            @Param("boardId") long boardId,
            @Param("reviewIds") Collection<UUID> reviewIds);

    /** The results that each piece rests on, in its order. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackRepository$Rested(
            s.feedbackId, s.resultId, s.cited)
        FROM BoardFeedbackSource s
        WHERE s.workspaceId = :workspaceId AND s.feedbackId IN (:feedbackIds) AND s.resultId IS NOT NULL
        ORDER BY s.feedbackId, s.ordinal
        """)
    List<Rested> findResults(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    record Rested(UUID feedbackId, UUID resultId, boolean cited) {}
}
