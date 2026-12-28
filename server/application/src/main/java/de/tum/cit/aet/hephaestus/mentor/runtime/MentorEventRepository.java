package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff.SealedBoardReview;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The sealed review events. Row-level security scopes each statement to the account, the board or the work place bound
 * to the transaction.
 */
interface MentorEventRepository extends Repository<MentorEvent, UUID> {
    /** For a board, the event has no account. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_event (id, owner_kind, board_id, kind, disposition, workspace_id, review_id, job_id,
              admission_digest, occurred_at, received_at)
            VALUES (:id, 'BOARD', :#{#s.boardId()}, 'REVIEW_SEALED', 'PENDING', :#{#s.workspaceId()}, :#{#s.reviewId()},
              :#{#s.jobId()}, :#{#s.admissionDigest()}, :#{#s.sealedAt()}, :receivedAt)
            ON CONFLICT (review_id, workspace_id) DO NOTHING
            """, nativeQuery = true)
    int insertBoardReviewSealed(
            @Param("id") UUID id, @Param("s") SealedBoardReview sealed, @Param("receivedAt") Instant receivedAt);

    /** The review's event, when the bound board owns it for the same job and admission. */
    @Query(value = """
            SELECT CAST(id AS text) FROM mentor_event
            WHERE workspace_id = :#{#s.workspaceId()} AND review_id = :#{#s.reviewId()}
              AND board_id = :#{#s.boardId()} AND job_id = :#{#s.jobId()}
              AND admission_digest = :#{#s.admissionDigest()} AND owner_kind = 'BOARD'
            """, nativeQuery = true)
    Optional<String> findBoardReviewSealed(@Param("s") SealedBoardReview sealed);
}
