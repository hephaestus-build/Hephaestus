package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The lease SQL of a project team's attempts, on the database clock, as {@link MentorAttemptRepository} is a person's.
 * Each statement names the team and its workspace and locks one row kind: the request before the attempt, in separate
 * statements. Claim and control locks are {@code SKIP LOCKED}, so neither ever waits.
 */
@WorkspaceAgnostic("Every statement names the team's workspace; row-level security scopes it to the bound team")
public interface MentorTeamAttemptRepository extends Repository<MentorAttempt, UUID> {
    /**
     * The project teams after ({@code afterWorkspace}, {@code afterTeam}), in that order, with a sealed review that
     * waits for intake or a live request. IDs only: the caller binds each team before it reads a row of it.
     */
    @Query(
            value = "SELECT workspace, team FROM public.mentor_review_teams(:afterWorkspace, :afterTeam, :limit)",
            nativeQuery = true)
    List<Team> teams(
            @Param("afterWorkspace") long afterWorkspace,
            @Param("afterTeam") UUID afterTeam,
            @Param("limit") int limit);

    /** The team's serialization row, or nothing while another transition holds it. */
    @Query(value = """
            SELECT team_id FROM mentor_team_owner WHERE workspace_id = :workspace AND team_id = :team
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockOwnerOrSkip(@Param("workspace") long workspace, @Param("team") UUID team);

    /** The team's leases that still run; the owner row is held, so no other claim of the team changes them. */
    @Query(value = """
            SELECT count(*) AS total, count(*) FILTER (WHERE work_class = 'BACKGROUND') AS background
            FROM mentor_attempt
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND state = 'LEASED'
                AND leased_until > clock_timestamp()
            """, nativeQuery = true)
    MentorAttemptRepository.LiveLeases liveLeases(@Param("workspace") long workspace, @Param("team") UUID team);

    /** Attempts of the class that a claim may take, oldest first. It locks nothing; each claim checks again. */
    @Query(value = """
            SELECT a.id AS attempt, a.request_id AS request, a.request_version AS version
            FROM mentor_attempt a
            JOIN mentor_request r ON r.team_id = a.team_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.team_id = :team AND a.owner_kind = 'TEAM'
                AND r.workspace_id = :workspace AND r.owner_kind = 'TEAM'
                AND a.work_class = :workClass AND a.deadline > clock_timestamp()
                AND ((a.state = 'QUEUED' AND a.due_at <= clock_timestamp())
                    OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp() AND a.claims < :maxClaims))
                AND r.state IN ('OPEN', 'RUNNING') AND r.version = a.request_version
                AND r.deadline > clock_timestamp()
            ORDER BY a.due_at, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<MentorAttemptRepository.Due> due(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("workClass") String workClass,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit);

    /** The live request at this version, or nothing when it moved, settled, expired or is held by another claim. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING') AND deadline > clock_timestamp()
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveRequestOrSkip(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("version") int version);

    /**
     * Leases a due attempt under a new epoch and token, capped at its work deadline, or nothing when another claim
     * holds it. A lapsed lease is taken again only while its claims last.
     */
    @Query(value = """
            WITH due AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
                    AND deadline > clock_timestamp()
                    AND ((state = 'QUEUED' AND due_at <= clock_timestamp())
                        OR (state = 'LEASED' AND leased_until <= clock_timestamp() AND claims < :maxClaims))
                FOR UPDATE SKIP LOCKED),
            leased AS (
                UPDATE mentor_attempt t
                SET state = 'LEASED', lease_epoch = t.lease_epoch + 1, lease_token = :token, claims = t.claims + 1,
                    leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), t.deadline)
                FROM due WHERE t.id = due.id AND t.workspace_id = :workspace AND t.team_id = :team
                    AND t.owner_kind = 'TEAM'
                RETURNING t.lease_epoch AS epoch, t.leased_until AS leased_until)
            SELECT epoch, leased_until AS "leasedUntil" FROM leased
            """, nativeQuery = true)
    Optional<MentorAttemptRepository.Leased> leaseOrSkip(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("attempt") UUID attempt,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds,
            @Param("maxClaims") int maxClaims);

    /**
     * Ends the team's queued or lapsed attempts that a newer request version replaced, as {@code VERSION_STALE}. The
     * version only rises, so the request is read without a lock. A held lease fails its next check instead.
     */
    @Modifying
    @Query(value = """
            WITH stale AS (
                SELECT a.id FROM mentor_attempt a
                JOIN mentor_request r ON r.team_id = a.team_id AND r.id = a.request_id
                WHERE a.workspace_id = :workspace AND a.team_id = :team AND a.owner_kind = 'TEAM'
                    AND r.owner_kind = 'TEAM' AND r.version > a.request_version
                    AND (a.state = 'QUEUED' OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp()))
                FOR UPDATE OF a SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = 'VERSION_STALE', ended_at = clock_timestamp()
            FROM stale WHERE t.id = stale.id AND t.workspace_id = :workspace AND t.team_id = :team
                AND t.owner_kind = 'TEAM'
            """, nativeQuery = true)
    int endStaleOrSkip(@Param("workspace") long workspace, @Param("team") UUID team);

    /** Under the request lock that the claim holds. */
    @Modifying
    @Query(value = """
            UPDATE mentor_request SET state = 'RUNNING'
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND state = 'OPEN'
            """, nativeQuery = true)
    int markRunning(@Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** The live request at this version, held against a settle and a new version while the caller runs. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING') AND deadline > clock_timestamp()
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareLiveRequest(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("version") int version);

    /**
     * The team's attempt while the claim's epoch and token still hold it, held for {@link #renew}. It names no time
     * condition: PostgreSQL rechecks a row lock's conditions only on a row that changed while it waited, so the update
     * reads the time after this lock.
     */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token AND state = 'LEASED'
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockHeldLease(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    /** Extends a running lease, never past the work deadline. The caller holds the attempt ({@link #lockHeldLease}). */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), deadline)
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token
                AND state = 'LEASED' AND leased_until > clock_timestamp() AND deadline > clock_timestamp()
            """, nativeQuery = true)
    int renew(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds);

    /**
     * The team's live requests that a precedence rule ends, with the rule's request reason and the review a review
     * request answers, as {@link MentorAttemptRepository#OVERDUE} is a person's. A renew that extended the lease before
     * it lapsed can still commit after a read without a lock, so only {@link #overdueHeld} decides.
     */
    String OVERDUE = """
            SELECT r.id AS request, r.review_id AS review,
                CASE WHEN r.deadline <= clock_timestamp() THEN 'DEADLINE_PASSED'
                    WHEN a.deadline <= clock_timestamp() THEN 'TIMED_OUT'
                    ELSE 'ATTEMPTS_EXHAUSTED' END AS reason
            FROM mentor_request r
            LEFT JOIN mentor_attempt a ON a.team_id = r.team_id AND a.request_id = r.id
                AND a.request_version = r.version AND a.owner_kind = 'TEAM' AND a.state <> 'ENDED'
            WHERE r.workspace_id = :workspace AND r.team_id = :team AND r.owner_kind = 'TEAM'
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
            @Param("team") UUID team,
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
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("maxClaims") int maxClaims);

    /** The live request, or nothing when it settled or another transition holds it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveOrSkip(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** The request's attempts that have not ended. The caller holds the request, so no attempt is added meanwhile. */
    @Query(value = """
            SELECT count(*) FROM mentor_attempt
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND request_id = :request
                AND state <> 'ENDED'
            """, nativeQuery = true)
    int liveAttempts(@Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** Ends the request's attempts that have not ended, skipping any that another transition holds. */
    @Modifying
    @Query(value = """
            WITH live AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND request_id = :request
                    AND state <> 'ENDED'
                FOR UPDATE SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            FROM live WHERE t.id = live.id AND t.workspace_id = :workspace AND t.team_id = :team
                AND t.owner_kind = 'TEAM'
            """, nativeQuery = true)
    int endLiveOrSkip(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("reason") String reason);

    /**
     * Settles the live request that the caller holds. A team's review request records its one outcome, the team post,
     * as not run; the person's outcomes stay empty. A question has no outcome columns.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = clock_timestamp(),
                post_outcome = CASE WHEN kind = 'REVIEW' THEN 'NOT_RUN' END
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settle(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") String reason);

    interface Team {
        long getWorkspace();

        UUID getTeam();
    }

    interface Overdue {
        UUID getRequest();

        @Nullable
        UUID getReview();

        String getReason();
    }
}
