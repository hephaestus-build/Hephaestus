package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
            SELECT a.id AS attempt, a.request_id AS request, a.request_version AS version, r.review_id AS review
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
    List<Due> due(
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
                RETURNING t.lease_epoch AS epoch, t.leased_until AS leased_until, t.claims AS claims)
            SELECT epoch, leased_until AS "leasedUntil", claims FROM leased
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

    /** Moves a queued attempt's due time on, with no lease and no claim; the claim holds the attempt's request. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET due_at = clock_timestamp() + make_interval(secs => :wait)
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
                AND state = 'QUEUED'
            """, nativeQuery = true)
    int postpone(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("attempt") UUID attempt,
            @Param("wait") double waitSeconds);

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
     * The team's live requests that a precedence rule ends, with the rule's request reason and the request's
     * review, as {@link MentorAttemptRepository#OVERDUE} is a person's. A renew that extended the lease before
     * it lapsed can still commit after a read without a lock, so only {@link #overdueHeld} decides.
     */
    String OVERDUE = """
            SELECT r.id AS request, r.review_id AS review,
                CASE WHEN r.deadline <= clock_timestamp() THEN 'DEADLINE_PASSED'
                    WHEN a.deadline <= clock_timestamp() THEN 'TIMED_OUT'
                    ELSE 'ATTEMPTS_EXHAUSTED' END AS reason,
                a.id AS attempt, a.lease_epoch AS epoch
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

    /**
     * Settles the live request that the caller holds with a commit's outcome: a team's review request records its
     * decision's post code, or {@code NOT_RUN} when no decision names it, and its decision's advice code: what became of
     * the team's guidance, null when no decision names it.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = clock_timestamp(),
                post_outcome = CASE WHEN kind = 'REVIEW'
                    THEN COALESCE(CAST(:#{#d?.post()?.name()} AS varchar), 'NOT_RUN') END,
                advice_outcome = CASE WHEN kind = 'REVIEW' THEN CAST(:#{#d?.advice()?.name()} AS varchar) END
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settleDecided(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("d") @Nullable ReviewDecision decision);

    /** The team's serialization row, waited for: a commit serializes with the team's claims. */
    @Query(value = """
            SELECT team_id FROM mentor_team_owner WHERE workspace_id = :workspace AND team_id = :team FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockOwner(@Param("workspace") long workspace, @Param("team") UUID team);

    /** The request that answers the asker's question in the team's discussion. It takes no lock. */
    @Query(value = """
            SELECT r.id FROM mentor_source s
            JOIN mentor_request r ON r.source_id = s.id AND r.workspace_id = s.workspace_id AND r.team_id = s.team_id
            WHERE s.workspace_id = :workspace AND s.team_id = :team AND s.owner_kind = 'TEAM' AND s.transport = 'APP'
                AND s.native_message_id = :message AND s.account_id = :asker
                AND r.owner_kind = 'TEAM' AND r.kind = 'MESSAGE'
            """, nativeQuery = true)
    Optional<UUID> questionRequest(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("message") String message,
            @Param("asker") long asker);

    /** The request, whatever its state, held against every other transition. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockRequest(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** The request, whatever its state, held against a settle while the caller checks it or reads for it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :request
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareRequest(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

    /** The attempt, whatever its state; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockAttempt(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("attempt") UUID attempt);

    /** The attempt, held against its end while a read runs; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND id = :attempt
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareAttempt(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("attempt") UUID attempt);

    /** As {@link MentorAttemptRepository#held}, for a team's attempt. */
    @Query(value = """
            SELECT (a.state = 'LEASED' AND a.lease_epoch = :epoch AND a.lease_token = :token
                    AND a.leased_until > clock_timestamp() AND a.deadline > clock_timestamp()) AS held,
                r.state IN ('OPEN', 'RUNNING') AS live, r.version = a.request_version AS current,
                r.state AS "requestState"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.team_id = a.team_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.team_id = :team AND a.owner_kind = 'TEAM'
                AND r.workspace_id = :workspace AND r.owner_kind = 'TEAM' AND a.id = :attempt
            """, nativeQuery = true)
    MentorAttemptRepository.Held held(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    @Query("""
            SELECT r FROM MentorRequest r
            WHERE r.workspaceId = :workspace AND r.teamId = :team AND r.id = :id
                AND r.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.TEAM
            """)
    Optional<MentorRequest> requestOf(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("id") UUID id);

    @Query("""
            SELECT a FROM MentorAttempt a
            WHERE a.workspaceId = :workspace AND a.teamId = :team AND a.id = :id
                AND a.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.TEAM
            """)
    Optional<MentorAttempt> attemptOf(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("id") UUID id);

    /** Freezes the admitted route on the held attempt, once, as {@link MentorAttemptRepository#freeze}. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET route_payer = :#{#r.payer().name()},
                route_workspace_id = CAST(:#{#r.workspaceId()} AS bigint),
                route_model_catalog = :#{#r.catalog().name()}, route_model_id = :#{#r.modelId()},
                route_connection_id = :#{#r.connectionId()}
            WHERE workspace_id = :#{#l.team().workspaceId()} AND team_id = :#{#l.team().teamId()}
                AND owner_kind = 'TEAM' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
                AND route_payer IS NULL
            """, nativeQuery = true)
    int freeze(@Param("l") TeamAttemptLease lease, @Param("r") FrozenRoute route);

    /** Ends the attempt that the lease holds; the caller holds the attempt. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            WHERE workspace_id = :#{#l.team().workspaceId()} AND team_id = :#{#l.team().teamId()}
                AND owner_kind = 'TEAM' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
            """, nativeQuery = true)
    int endHeld(@Param("l") TeamAttemptLease lease, @Param("reason") String reason);

    /**
     * The request that a team's attempt answers, its kind and its review. It locks nothing; none changes after intake.
     */
    @Query(value = """
            SELECT a.request_id AS request, r.kind AS kind, r.review_id AS review
            FROM mentor_attempt a
            JOIN mentor_request r ON r.team_id = a.team_id AND r.id = a.request_id
            WHERE a.workspace_id = :workspace AND a.team_id = :team AND a.owner_kind = 'TEAM'
                AND r.workspace_id = :workspace AND r.owner_kind = 'TEAM' AND a.id = :attempt
            """, nativeQuery = true)
    Optional<Answers> answers(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("attempt") UUID attempt);

    /** What the attempt's reads recorded, in order. */
    @Query(value = """
            SELECT kind, ref_id AS "refId" FROM mentor_attempt_basis_edge
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND attempt_id = :attempt
            ORDER BY ordinal
            """, nativeQuery = true)
    List<Read> reads(@Param("workspace") long workspace, @Param("team") UUID team, @Param("attempt") UUID attempt);

    interface Read {
        String getKind();

        String getRefId();
    }

    interface Answers {
        UUID getRequest();

        String getKind();

        UUID getReview();
    }

    /** A due attempt, with the review that its request answers or, for a question, the one its thread discusses. */
    interface Due extends MentorAttemptRepository.Due {
        UUID getReview();
    }

    interface Team {
        long getWorkspace();

        UUID getTeam();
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
}
