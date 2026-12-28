package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The lease SQL of a board's attempts, on the database clock.
 * Each statement names the board and its workspace and locks one row kind: the request before the attempt, in separate
 * statements. Claim and control locks are {@code SKIP LOCKED}, so neither ever waits.
 */
@WorkspaceAgnostic("Every statement names the board's workspace; row-level security scopes it to the bound board")
public interface MentorBoardAttemptRepository extends Repository<MentorAttempt, UUID> {
    /**
     * The boards after ({@code afterWorkspace}, {@code afterBoard}), in that order, with a sealed review that
     * waits for intake or a live request. IDs only: the caller binds each board before it reads a row of it.
     */
    @Query(
            value = "SELECT workspace, board FROM public.mentor_review_boards(:afterWorkspace, :afterBoard, :limit)",
            nativeQuery = true)
    List<Board> boards(
            @Param("afterWorkspace") long afterWorkspace,
            @Param("afterBoard") long afterBoard,
            @Param("limit") int limit);

    /** The board's leases that still run; the owner row is held, so no other claim of the board changes them. */
    @Query(value = """
            SELECT count(*) AS total, count(*) FILTER (WHERE work_class = 'BACKGROUND') AS background
            FROM mentor_attempt
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND state = 'LEASED'
                AND leased_until > clock_timestamp()
            """, nativeQuery = true)
    LiveLeases liveLeases(@Param("workspace") long workspace, @Param("board") long board);

    /** Attempts of the class that a claim may take, oldest first. It locks nothing; each claim checks again. */
    @Query(value = """
            SELECT a.id AS attempt, a.request_id AS request, a.request_version AS version, r.review_id AS review
            FROM mentor_attempt a
            JOIN mentor_request r ON r.board_id = a.board_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.board_id = :board AND a.owner_kind = 'BOARD'
                AND r.workspace_id = :workspace AND r.owner_kind = 'BOARD' AND r.kind = 'REVIEW'
                AND a.work_class = :workClass AND a.deadline > clock_timestamp()
                AND ((a.state = 'QUEUED' AND a.due_at <= clock_timestamp())
                    OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp() AND a.claims < :maxClaims))
                AND r.state IN ('OPEN', 'RUNNING') AND r.version = a.request_version
                AND r.deadline > clock_timestamp()
            ORDER BY a.due_at, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<Due> due(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("workClass") String workClass,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit);

    /** The live request at this version, or nothing when it moved, settled, expired or is held by another claim. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING') AND deadline > clock_timestamp()
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveRequestOrSkip(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("version") int version);

    /**
     * Leases a due attempt under a new epoch and token, capped at its work deadline, or nothing when another claim
     * holds it. A lapsed lease is taken again only while its claims last.
     */
    @Query(value = """
            WITH due AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
                    AND deadline > clock_timestamp()
                    AND ((state = 'QUEUED' AND due_at <= clock_timestamp())
                        OR (state = 'LEASED' AND leased_until <= clock_timestamp() AND claims < :maxClaims))
                FOR UPDATE SKIP LOCKED),
            leased AS (
                UPDATE mentor_attempt t
                SET state = 'LEASED', lease_epoch = t.lease_epoch + 1, lease_token = :token, claims = t.claims + 1,
                    leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), t.deadline)
                FROM due WHERE t.id = due.id AND t.workspace_id = :workspace AND t.board_id = :board
                    AND t.owner_kind = 'BOARD'
                RETURNING t.lease_epoch AS epoch, t.leased_until AS leased_until, t.claims AS claims)
            SELECT epoch, leased_until AS "leasedUntil", claims FROM leased
            """, nativeQuery = true)
    Optional<Leased> leaseOrSkip(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("attempt") UUID attempt,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds,
            @Param("maxClaims") int maxClaims);

    /**
     * Ends the board's queued or lapsed attempts that a newer request version replaced, as {@code VERSION_STALE}. The
     * version only rises, so the request is read without a lock. A held lease fails its next check instead.
     */
    @Modifying
    @Query(value = """
            WITH stale AS (
                SELECT a.id FROM mentor_attempt a
                JOIN mentor_request r ON r.board_id = a.board_id AND r.id = a.request_id
                WHERE a.workspace_id = :workspace AND a.board_id = :board AND a.owner_kind = 'BOARD'
                    AND r.owner_kind = 'BOARD' AND r.version > a.request_version
                    AND (a.state = 'QUEUED' OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp()))
                FOR UPDATE OF a SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = 'VERSION_STALE', ended_at = clock_timestamp()
            FROM stale WHERE t.id = stale.id AND t.workspace_id = :workspace AND t.board_id = :board
                AND t.owner_kind = 'BOARD'
            """, nativeQuery = true)
    int endStaleOrSkip(@Param("workspace") long workspace, @Param("board") long board);

    /** Under the request lock that the claim holds. */
    @Modifying
    @Query(value = """
            UPDATE mentor_request SET state = 'RUNNING'
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND state = 'OPEN'
            """, nativeQuery = true)
    int markRunning(@Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    /** Moves a queued attempt's due time on, with no lease and no claim; the claim holds the attempt's request. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET due_at = clock_timestamp() + make_interval(secs => :wait)
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
                AND state = 'QUEUED'
            """, nativeQuery = true)
    int postpone(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("attempt") UUID attempt,
            @Param("wait") double waitSeconds);

    /** The live request at this version, held against a settle and a new version while the caller runs. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING') AND deadline > clock_timestamp()
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareLiveRequest(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("version") int version);

    /**
     * The board's attempt while the claim's epoch and token still hold it, held for {@link #renew}. It names no time
     * condition: PostgreSQL rechecks a row lock's conditions only on a row that changed while it waited, so the update
     * reads the time after this lock.
     */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token AND state = 'LEASED'
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockHeldLease(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    /** Extends a running lease, never past the work deadline. The caller holds the attempt ({@link #lockHeldLease}). */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), deadline)
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token
                AND state = 'LEASED' AND leased_until > clock_timestamp() AND deadline > clock_timestamp()
            """, nativeQuery = true)
    int renew(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds);

    /**
     * The board's live requests that a precedence rule ends, with the rule's request reason and the request's
     * review. A renew that extended the lease before
     * it lapsed can still commit after a read without a lock, so only {@link #overdueHeld} decides.
     */
    String OVERDUE = """
            SELECT r.id AS request, r.review_id AS review,
                CASE WHEN r.deadline <= clock_timestamp() THEN 'DEADLINE_PASSED'
                    WHEN a.deadline <= clock_timestamp() THEN 'TIMED_OUT'
                    ELSE 'ATTEMPTS_EXHAUSTED' END AS reason,
                a.id AS attempt, a.lease_epoch AS epoch
            FROM mentor_request r
            LEFT JOIN mentor_attempt a ON a.board_id = r.board_id AND a.request_id = r.id
                AND a.request_version = r.version AND a.owner_kind = 'BOARD' AND a.state <> 'ENDED'
            WHERE r.workspace_id = :workspace AND r.board_id = :board AND r.owner_kind = 'BOARD'
                AND r.state IN ('OPEN', 'RUNNING')
                AND (r.deadline <= clock_timestamp() OR a.deadline <= clock_timestamp()
                    OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp() AND a.claims >= :maxClaims))
            """;

    /** The control pass's candidates of the kind ({@link #OVERDUE}), by request deadline. It locks nothing. */
    @Query(value = OVERDUE + """
                AND r.kind = :kind
            ORDER BY r.deadline, r.id
            LIMIT :limit
            """, nativeQuery = true)
    List<Overdue> overdue(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("kind") String kind,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit);

    /**
     * The request's precedence rule ({@link #OVERDUE}), or nothing when no rule holds. Read after {@link
     * #lockLiveOrSkip}: a claim, a renew and an ending hold the request before the attempt, so none of them is still
     * running, and this statement reads the time after the lock.
     */
    @Query(value = OVERDUE + """
                AND r.id = :request
            """, nativeQuery = true)
    Optional<Overdue> overdueHeld(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("maxClaims") int maxClaims);

    /** The live request, or nothing when it settled or another transition holds it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveOrSkip(
            @Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    /** The request's attempts that have not ended. The caller holds the request, so no attempt is added meanwhile. */
    @Query(value = """
            SELECT count(*) FROM mentor_attempt
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND request_id = :request
                AND state <> 'ENDED'
            """, nativeQuery = true)
    int liveAttempts(@Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    /** Ends the request's attempts that have not ended, skipping any that another transition holds. */
    @Modifying
    @Query(value = """
            WITH live AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND request_id = :request
                    AND state <> 'ENDED'
                FOR UPDATE SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            FROM live WHERE t.id = live.id AND t.workspace_id = :workspace AND t.board_id = :board
                AND t.owner_kind = 'BOARD'
            """, nativeQuery = true)
    int endLiveOrSkip(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("reason") String reason);

    /**
     * Settles the live request that the caller holds. A board's review request records its one outcome, the board post,
     * as not run; the person's outcomes stay empty.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = clock_timestamp(),
                post_outcome = CASE WHEN kind = 'REVIEW' THEN 'NOT_RUN' END
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settle(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") String reason);

    /**
     * Settles the live request that the caller holds with a commit's outcome: a board's review request records its
     * decision's post code, or {@code NOT_RUN} when no decision names it, and its decision's advice code, null when no decision names it.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = clock_timestamp(),
                post_outcome = CASE WHEN kind = 'REVIEW'
                    THEN COALESCE(CAST(:#{#d?.post()?.name()} AS varchar), 'NOT_RUN') END,
                advice_outcome = CASE WHEN kind = 'REVIEW' THEN CAST(:#{#d?.advice()?.name()} AS varchar) END
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settleDecided(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("d") @Nullable ReviewDecision decision);

    /** The board's serialization row, waited for: a commit serializes with the board's claims. */
    @Query(value = """
            SELECT board_id FROM mentor_board_owner WHERE workspace_id = :workspace AND board_id = :board FOR UPDATE
            """, nativeQuery = true)
    Optional<Long> lockOwner(@Param("workspace") long workspace, @Param("board") long board);

    /** The request, whatever its state, held against every other transition. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockRequest(
            @Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    /** The request, whatever its state, held against a settle while the caller checks it or reads for it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :request
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareRequest(
            @Param("workspace") long workspace, @Param("board") long board, @Param("request") UUID request);

    /** The attempt, whatever its state; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockAttempt(
            @Param("workspace") long workspace, @Param("board") long board, @Param("attempt") UUID attempt);

    /** The attempt, held against its end while a read runs; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND id = :attempt
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareAttempt(
            @Param("workspace") long workspace, @Param("board") long board, @Param("attempt") UUID attempt);

    /** Reads the current lease and request state. */
    @Query(value = """
            SELECT (a.state = 'LEASED' AND a.lease_epoch = :epoch AND a.lease_token = :token
                    AND a.leased_until > clock_timestamp() AND a.deadline > clock_timestamp()) AS held,
                r.state IN ('OPEN', 'RUNNING') AS live, r.version = a.request_version AS current,
                r.state AS "requestState"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.board_id = a.board_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.board_id = :board AND a.owner_kind = 'BOARD'
                AND r.workspace_id = :workspace AND r.owner_kind = 'BOARD' AND a.id = :attempt
            """, nativeQuery = true)
    Held held(
            @Param("workspace") long workspace,
            @Param("board") long board,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    @Query("""
            SELECT r FROM MentorRequest r
            WHERE r.workspaceId = :workspace AND r.boardId = :board AND r.id = :id
                AND r.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.BOARD
            """)
    Optional<MentorRequest> requestOf(
            @Param("workspace") long workspace, @Param("board") long board, @Param("id") UUID id);

    @Query("""
            SELECT a FROM MentorAttempt a
            WHERE a.workspaceId = :workspace AND a.boardId = :board AND a.id = :id
                AND a.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.BOARD
            """)
    Optional<MentorAttempt> attemptOf(
            @Param("workspace") long workspace, @Param("board") long board, @Param("id") UUID id);

    /** Freezes the admitted route on the held attempt, once. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET route_workspace_id = :#{#r.workspaceId()},
                route_model_catalog = :#{#r.catalog().name()}, route_model_id = :#{#r.modelId()},
                route_connection_id = :#{#r.connectionId()}
            WHERE workspace_id = :#{#l.board().workspaceId()} AND board_id = :#{#l.board().boardId()}
                AND owner_kind = 'BOARD' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
                AND route_model_catalog IS NULL
            """, nativeQuery = true)
    int freeze(@Param("l") BoardAttemptLease lease, @Param("r") FrozenRoute route);

    /** Ends the attempt that the lease holds; the caller holds the attempt. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            WHERE workspace_id = :#{#l.board().workspaceId()} AND board_id = :#{#l.board().boardId()}
                AND owner_kind = 'BOARD' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
            """, nativeQuery = true)
    int endHeld(@Param("l") BoardAttemptLease lease, @Param("reason") String reason);

    /**
     * The request that a board's attempt answers, its kind and its review. It locks nothing; none changes after intake.
     */
    @Query(value = """
            SELECT a.request_id AS request, r.kind AS kind, r.review_id AS review
            FROM mentor_attempt a
            JOIN mentor_request r ON r.board_id = a.board_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.board_id = :board AND a.owner_kind = 'BOARD'
                AND r.workspace_id = :workspace AND r.owner_kind = 'BOARD' AND a.id = :attempt
            """, nativeQuery = true)
    Optional<Answers> answers(
            @Param("workspace") long workspace, @Param("board") long board, @Param("attempt") UUID attempt);

    /** What the attempt's reads recorded, in order. */
    @Query(value = """
            SELECT kind, ref_id AS "refId" FROM mentor_attempt_basis_edge
            WHERE workspace_id = :workspace AND board_id = :board AND owner_kind = 'BOARD' AND attempt_id = :attempt
            ORDER BY ordinal
            """, nativeQuery = true)
    List<Read> reads(@Param("workspace") long workspace, @Param("board") long board, @Param("attempt") UUID attempt);

    interface Read {
        String getKind();

        String getRefId();
    }

    interface Answers {
        UUID getRequest();

        String getKind();

        UUID getReview();
    }

    /** A due attempt, with the review that its request answers. */
    interface Due {
        UUID getAttempt();

        UUID getRequest();

        int getVersion();

        UUID getReview();
    }

    interface Board {
        long getWorkspace();

        long getBoard();
    }

    interface Overdue {
        UUID getRequest();

        UUID getReview();

        String getReason();

        @Nullable
        UUID getAttempt();

        @Nullable
        Long getEpoch();
    }

    interface Held {
        boolean getHeld();

        boolean getLive();

        boolean getCurrent();

        String getRequestState();
    }

    interface LiveLeases {
        long getTotal();

        long getBackground();
    }

    interface Leased {
        long getEpoch();

        Instant getLeasedUntil();

        int getClaims();
    }
}
