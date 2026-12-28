package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The board's owner scope and the workspace and board keys limit each read and write to that board. */
@WorkspaceAgnostic("Each board is bound before intake")
interface MentorReviewRepository extends Repository<MentorEvent, UUID> {
    @Query(value = """
            SELECT id, workspace_id AS "workspaceId", review_id AS "reviewId", job_id AS "jobId",
                admission_digest AS "admissionDigest",
                occurred_at + make_interval(secs => :lifetime) <= clock_timestamp() AS expired
            FROM mentor_event
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND kind = 'REVIEW_SEALED'
                AND disposition = 'PENDING'
            ORDER BY occurred_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Pending> lockPendingBoardOrSkip(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("lifetime") double lifetimeSeconds,
            @Param("limit") int limit);

    /** Opens a request for a board's sealed review. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind, board_id)
            SELECT :request, NULL, 'REVIEW', e.id, e.review_id, e.workspace_id, 1, 'OPEN', clock_timestamp(),
                e.occurred_at + make_interval(secs => :lifetime), 'BOARD', e.board_id
            FROM mentor_event e
            WHERE e.id = :event AND e.workspace_id = :workspace AND e.board_id = :board AND e.owner_kind = 'BOARD'
            """, nativeQuery = true)
    int openBoardRequest(
            @Param("request") UUID request,
            @Param("event") UUID event,
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("lifetime") double lifetimeSeconds);

    /** Queues an attempt for a board's request. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at, owner_kind, board_id, workspace_id)
            SELECT :id, NULL, r.id, r.version, 'BACKGROUND', 'QUEUED', 0, 0, clock_timestamp(), r.deadline,
                clock_timestamp(), 'BOARD', r.board_id, r.workspace_id
            FROM mentor_request r
            WHERE r.id = :request AND r.workspace_id = :workspace AND r.board_id = :board AND r.owner_kind = 'BOARD'
            """, nativeQuery = true)
    int queueBoardAttempt(
            @Param("id") UUID id,
            @Param("request") UUID request,
            @Param("workspace") long workspace,
            @Param("board") long board);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'OPENED', request_id = :request
            WHERE id = :id AND workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int markBoardOpened(
            @Param("id") UUID id,
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'RECORDED', reason = :reason
            WHERE id = :id AND workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int recordBoard(
            @Param("id") UUID id,
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("reason") String reason);

    /** The sealed review for a board's review request. It locks nothing. */
    @Query(value = """
            SELECT e.workspace_id AS "workspaceId", e.review_id AS "reviewId", e.job_id AS "jobId",
                e.admission_digest AS "admissionDigest"
            FROM mentor_request r
            JOIN mentor_event e ON e.id = r.event_id AND e.workspace_id = r.workspace_id AND e.board_id = r.board_id
            WHERE r.workspace_id = :workspace AND r.board_id = :board AND r.owner_kind = 'BOARD' AND e.owner_kind = 'BOARD'
                AND r.id = :request AND r.kind = 'REVIEW'
            """, nativeQuery = true)
    Optional<Sealed> sealedOfBoard(
            @Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    interface Sealed {
        long getWorkspaceId();

        UUID getReviewId();

        UUID getJobId();

        @Nullable
        String getAdmissionDigest();
    }

    interface Pending {
        UUID getId();

        long getWorkspaceId();

        UUID getReviewId();

        UUID getJobId();

        @Nullable
        String getAdmissionDigest();

        boolean getExpired();
    }
}
