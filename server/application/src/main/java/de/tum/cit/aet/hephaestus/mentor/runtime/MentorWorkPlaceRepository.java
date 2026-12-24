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
 * The SQL of a work place's sealed reviews (ADR 0160): its intake, its leases and its decision, as
 * {@link MentorReviewRepository} and {@link MentorAttemptRepository} are a person's. Each statement that reads the time
 * takes {@code now} from the caller's injected {@code Clock}, so a test controls it. Each statement names the workspace
 * and the work place, and row-level security scopes it to the bound work place. The work place has no owner row: a
 * transaction-scoped advisory lock on its key orders its transitions. Claim, intake and control locks are
 * {@code SKIP LOCKED}, so none of them ever waits.
 */
@WorkspaceAgnostic("Every statement names the work place's workspace; row-level security scopes it to the bound place")
interface MentorWorkPlaceRepository extends Repository<MentorRequest, UUID> {
    /**
     * The work places after ({@code afterWorkspace}, {@code afterPlace}), in that order, with a sealed review that waits
     * for intake or a live request. IDs only: the caller binds each work place before it reads a row of it.
     */
    @Query(
            value = "SELECT workspace, work_place AS \"workPlace\""
                    + " FROM public.mentor_review_work_places(:afterWorkspace, :afterPlace, :limit)",
            nativeQuery = true)
    List<Place> places(
            @Param("afterWorkspace") long afterWorkspace,
            @Param("afterPlace") long afterPlace,
            @Param("limit") int limit);

    /**
     * Up to {@code limit} work places with an attempt that a claim may take now, the one whose request ends first
     * leading. A work place whose attempt holds a live lease is left out. IDs only. {@code now} is the Clock's time,
     * which wrote the due times and leases.
     */
    @Query(
            value = "SELECT workspace, work_place AS \"workPlace\""
                    + " FROM public.mentor_review_work_places_due(:limit, :maxClaims, CAST(:now AS timestamptz))",
            nativeQuery = true)
    List<Place> due(@Param("limit") int limit, @Param("maxClaims") int maxClaims, @Param("now") Instant now);

    /** The work place's transition lock, or false while another transaction holds it. */
    @Query(value = """
            SELECT pg_try_advisory_xact_lock(hashtextextended(
                'mentor-work-place:' || CAST(:ws AS text) || ':' || CAST(:wp AS text), 0))
            """, nativeQuery = true)
    boolean tryLock(@Param("ws") long workspace, @Param("wp") long place);

    /** The work place's transition lock, waited for: a prepare and a commit serialize with its claims. */
    @Query(value = """
            SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(
                'mentor-work-place:' || CAST(:ws AS text) || ':' || CAST(:wp AS text), 0))) locked
            """, nativeQuery = true)
    int lock(@Param("ws") long workspace, @Param("wp") long place);

    /** The work place's sealed reviews that wait for intake, oldest first, each held against a second pass. */
    @Query(value = """
            SELECT id, workspace_id AS "workspaceId", review_id AS "reviewId", job_id AS "jobId",
                admission_digest AS "admissionDigest",
                occurred_at + make_interval(secs => :lifetime) <= CAST(:now AS timestamptz) AS expired
            FROM mentor_event
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND kind = 'REVIEW_SEALED'
                AND disposition = 'PENDING'
            ORDER BY occurred_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<MentorReviewRepository.Pending> lockPendingOrSkip(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("lifetime") double lifetimeSeconds,
            @Param("limit") int limit,
            @Param("now") Instant now);

    /** Request v1 of a sealed review, due by the end of its lifetime from the seal. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, owner_kind, workspace_id, work_place_id, kind, event_id, review_id,
                version, state, opened_at, deadline)
            SELECT :request, 'WORK_PLACE', e.workspace_id, e.work_place_id, 'REVIEW', e.id, e.review_id, 1, 'OPEN',
                CAST(:now AS timestamptz), e.occurred_at + make_interval(secs => :lifetime)
            FROM mentor_event e
            WHERE e.id = :event AND e.workspace_id = :ws AND e.work_place_id = :wp AND e.owner_kind = 'WORK_PLACE'
            """, nativeQuery = true)
    int openRequest(
            @Param("request") UUID request,
            @Param("event") UUID event,
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("lifetime") double lifetimeSeconds,
            @Param("now") Instant now);

    /** The request's one background attempt, due now, with the request's deadline as its work deadline. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, owner_kind, workspace_id, work_place_id, request_id, request_version,
                work_class, state, claims, lease_epoch, due_at, deadline, created_at)
            SELECT :id, 'WORK_PLACE', r.workspace_id, r.work_place_id, r.id, r.version, 'BACKGROUND', 'QUEUED', 0, 0,
                CAST(:now AS timestamptz), r.deadline, CAST(:now AS timestamptz)
            FROM mentor_request r
            WHERE r.id = :request AND r.workspace_id = :ws AND r.work_place_id = :wp AND r.owner_kind = 'WORK_PLACE'
            """, nativeQuery = true)
    int queueAttempt(
            @Param("id") UUID id,
            @Param("request") UUID request,
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("now") Instant now);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'OPENED', request_id = :request
            WHERE id = :id AND workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int markOpened(
            @Param("id") UUID id, @Param("ws") long workspace, @Param("wp") long place, @Param("request") UUID request);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'RECORDED', reason = :reason
            WHERE id = :id AND workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int record(
            @Param("id") UUID id, @Param("ws") long workspace, @Param("wp") long place, @Param("reason") String reason);

    /** The sealed review that the request answers: its event's own job and admission. It locks nothing. */
    @Query(value = """
            SELECT e.workspace_id AS "workspaceId", e.review_id AS "reviewId", e.job_id AS "jobId",
                e.admission_digest AS "admissionDigest"
            FROM mentor_request r
            JOIN mentor_event e ON e.work_place_id = r.work_place_id AND e.id = r.event_id
            WHERE r.workspace_id = :ws AND r.work_place_id = :wp AND r.owner_kind = 'WORK_PLACE'
                AND e.workspace_id = :ws AND e.owner_kind = 'WORK_PLACE' AND r.id = :request AND r.kind = 'REVIEW'
            """, nativeQuery = true)
    Optional<MentorReviewRepository.Sealed> sealedOf(
            @Param("ws") long workspace, @Param("wp") long place, @Param("request") UUID request);

    /** Whether one of the work place's attempts holds a live lease; the caller holds the work place's lock. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM mentor_attempt
                WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND state = 'LEASED'
                    AND leased_until > CAST(:now AS timestamptz))
            """, nativeQuery = true)
    boolean leased(@Param("ws") long workspace, @Param("wp") long place, @Param("now") Instant now);

    /** Attempts that a claim may take, oldest first. It locks nothing; each claim checks again. */
    @Query(value = """
            SELECT a.id AS attempt, a.request_id AS request, a.request_version AS version
            FROM mentor_attempt a
            JOIN mentor_request r ON r.work_place_id = a.work_place_id AND r.id = a.request_id
            WHERE a.workspace_id = :ws AND a.work_place_id = :wp AND a.owner_kind = 'WORK_PLACE'
                AND r.workspace_id = :ws AND r.owner_kind = 'WORK_PLACE'
                AND a.deadline > CAST(:now AS timestamptz)
                AND ((a.state = 'QUEUED' AND a.due_at <= CAST(:now AS timestamptz))
                    OR (a.state = 'LEASED' AND a.leased_until <= CAST(:now AS timestamptz)
                        AND a.claims < :maxClaims))
                AND r.state IN ('OPEN', 'RUNNING') AND r.version = a.request_version
                AND r.deadline > CAST(:now AS timestamptz)
            ORDER BY a.due_at, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<MentorAttemptRepository.Due> dueAttempts(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit,
            @Param("now") Instant now);

    /** The live request at this version, or nothing when it settled, expired or another claim holds it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING') AND deadline > CAST(:now AS timestamptz)
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveRequestOrSkip(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("version") int version,
            @Param("now") Instant now);

    /** Moves a queued attempt's due time on, with no lease and no claim; the claim holds the attempt's request. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET due_at = CAST(:now AS timestamptz) + make_interval(secs => :wait)
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :attempt
                AND state = 'QUEUED'
            """, nativeQuery = true)
    int postpone(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("attempt") UUID attempt,
            @Param("wait") double waitSeconds,
            @Param("now") Instant now);

    /**
     * Leases a due attempt under a new epoch and token, capped at its work deadline, or nothing when another claim holds
     * it. A lapsed lease is taken again only while its claims last.
     */
    @Query(value = """
            WITH due AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :attempt
                    AND deadline > CAST(:now AS timestamptz)
                    AND ((state = 'QUEUED' AND due_at <= CAST(:now AS timestamptz))
                        OR (state = 'LEASED' AND leased_until <= CAST(:now AS timestamptz) AND claims < :maxClaims))
                FOR UPDATE SKIP LOCKED),
            leased AS (
                UPDATE mentor_attempt t
                SET state = 'LEASED', lease_epoch = t.lease_epoch + 1, lease_token = :token, claims = t.claims + 1,
                    leased_until = LEAST(CAST(:now AS timestamptz) + make_interval(secs => :lease), t.deadline)
                FROM due WHERE t.id = due.id AND t.workspace_id = :ws AND t.work_place_id = :wp
                    AND t.owner_kind = 'WORK_PLACE'
                RETURNING t.lease_epoch AS epoch, t.leased_until AS leased_until, t.claims AS claims)
            SELECT epoch, leased_until AS "leasedUntil", claims FROM leased
            """, nativeQuery = true)
    Optional<MentorAttemptRepository.Leased> leaseOrSkip(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("attempt") UUID attempt,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds,
            @Param("maxClaims") int maxClaims,
            @Param("now") Instant now);

    /** Under the request lock that the claim holds. */
    @Modifying
    @Query(value = """
            UPDATE mentor_request SET state = 'RUNNING'
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :request
                AND state = 'OPEN'
            """, nativeQuery = true)
    int markRunning(@Param("ws") long workspace, @Param("wp") long place, @Param("request") UUID request);

    /** The request, whatever its state, held against every other transition. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :request
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockRequest(@Param("ws") long workspace, @Param("wp") long place, @Param("request") UUID request);

    /** The attempt, whatever its state; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :attempt
                AND request_id = :request
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockAttempt(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("attempt") UUID attempt);

    /**
     * Whether the lease still holds the attempt, and where its request stands, at {@code now}. The caller holds both
     * rows and reads {@code now} after it takes them, so only the clock can change the answer.
     */
    @Query(value = """
            SELECT (a.state = 'LEASED' AND a.lease_epoch = :epoch AND a.lease_token = :token
                    AND a.leased_until > CAST(:now AS timestamptz)
                    AND a.deadline > CAST(:now AS timestamptz)) AS held,
                r.state IN ('OPEN', 'RUNNING') AS live, r.version = a.request_version AS current,
                r.state AS "requestState"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.work_place_id = a.work_place_id AND r.id = a.request_id
            WHERE a.workspace_id = :ws AND a.work_place_id = :wp AND a.owner_kind = 'WORK_PLACE'
                AND r.owner_kind = 'WORK_PLACE' AND a.id = :attempt
            """, nativeQuery = true)
    Optional<MentorAttemptRepository.Held> held(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token,
            @Param("now") Instant now);

    @Query("""
            SELECT r FROM MentorRequest r
            WHERE r.workspaceId = :ws AND r.workPlaceId = :wp AND r.ownerKind = :kind AND r.id = :id
            """)
    Optional<MentorRequest> requestOf(
            @Param("ws") long workspace, @Param("wp") long place, @Param("kind") OwnerKind kind, @Param("id") UUID id);

    @Query("""
            SELECT a FROM MentorAttempt a
            WHERE a.workspaceId = :ws AND a.workPlaceId = :wp AND a.ownerKind = :kind AND a.id = :id
            """)
    Optional<MentorAttempt> attemptOf(
            @Param("ws") long workspace, @Param("wp") long place, @Param("kind") OwnerKind kind, @Param("id") UUID id);

    /**
     * Freezes the admitted route on the held attempt, once: a reclaim keeps the route that an earlier claim froze. A
     * work place's route is the workspace's, so it has no personal terms.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET route_payer = :#{#r.payer().name()},
                route_workspace_id = CAST(:#{#r.workspaceId()} AS bigint),
                route_model_catalog = :#{#r.catalog().name()}, route_model_id = :#{#r.modelId()},
                route_connection_id = :#{#r.connectionId()}
            WHERE workspace_id = :#{#l.place().workspaceId()} AND work_place_id = :#{#l.place().workPlaceId()}
                AND owner_kind = 'WORK_PLACE' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
                AND route_payer IS NULL
            """, nativeQuery = true)
    int freeze(@Param("l") WorkPlaceAttemptLease lease, @Param("r") FrozenRoute route);

    /** Gives back the claim of a running lease, which stays. The caller holds the work place's lock. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET claims = claims - 1
            WHERE workspace_id = :#{#l.place().workspaceId()} AND work_place_id = :#{#l.place().workPlaceId()}
                AND owner_kind = 'WORK_PLACE' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
                AND leased_until > CAST(:now AS timestamptz)
            """, nativeQuery = true)
    int returnClaim(@Param("l") WorkPlaceAttemptLease lease, @Param("now") Instant now);

    /** Ends the attempt that the lease holds; the caller holds the attempt. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET state = 'ENDED', end_reason = :reason, ended_at = CAST(:now AS timestamptz)
            WHERE workspace_id = :#{#l.place().workspaceId()} AND work_place_id = :#{#l.place().workPlaceId()}
                AND owner_kind = 'WORK_PLACE' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
            """, nativeQuery = true)
    int endHeld(@Param("l") WorkPlaceAttemptLease lease, @Param("reason") String reason, @Param("now") Instant now);

    /**
     * Settles the live request that the caller holds, with its work outcome, or {@code NOT_RUN} when no decision names
     * one. A work place has no advice, contact or post outcome, so those stay empty.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = CAST(:now AS timestamptz),
                work_outcome = COALESCE(CAST(:#{#d?.work()?.name()} AS varchar), 'NOT_RUN'),
                work_refusal = CAST(:#{#d?.workRefusal()?.name()} AS varchar)
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :request
                AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settle(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("d") @Nullable ReviewDecision decision,
            @Param("now") Instant now);

    /**
     * The work place's live requests that a precedence rule ends, with the rule's request reason, as
     * {@link MentorAttemptRepository#OVERDUE} reads a person's. It locks nothing; only {@link #overdueHeld} decides.
     */
    String OVERDUE = """
            SELECT r.id AS request, r.version AS version,
                CASE WHEN r.deadline <= CAST(:now AS timestamptz) THEN 'DEADLINE_PASSED'
                    WHEN a.deadline <= CAST(:now AS timestamptz) THEN 'TIMED_OUT'
                    ELSE 'ATTEMPTS_EXHAUSTED' END AS reason,
                a.id AS attempt, a.lease_epoch AS epoch, r.workspace_id AS workspace
            FROM mentor_request r
            LEFT JOIN mentor_attempt a ON a.work_place_id = r.work_place_id AND a.request_id = r.id
                AND a.request_version = r.version AND a.owner_kind = 'WORK_PLACE' AND a.state <> 'ENDED'
            WHERE r.workspace_id = :ws AND r.work_place_id = :wp AND r.owner_kind = 'WORK_PLACE'
                AND r.state IN ('OPEN', 'RUNNING')
                AND (r.deadline <= CAST(:now AS timestamptz) OR a.deadline <= CAST(:now AS timestamptz)
                    OR (a.state = 'LEASED' AND a.leased_until <= CAST(:now AS timestamptz)
                        AND a.claims >= :maxClaims))
            """;

    @Query(value = OVERDUE + """
            ORDER BY r.deadline, r.id
            LIMIT :limit
            """, nativeQuery = true)
    List<MentorAttemptRepository.Overdue> overdue(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit,
            @Param("now") Instant now);

    /** The request's precedence rule at this version, read after {@link #lockLiveOrSkip}. */
    @Query(value = OVERDUE + """
                AND r.id = :request AND r.version = :version
            """, nativeQuery = true)
    Optional<MentorAttemptRepository.Overdue> overdueHeld(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("version") int version,
            @Param("maxClaims") int maxClaims,
            @Param("now") Instant now);

    /** The live request at the version that the overdue read saw, or nothing when another transition holds it. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :request
                AND version = :version AND state IN ('OPEN', 'RUNNING')
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveOrSkip(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("version") int version);

    /** The request's attempts that have not ended. The caller holds the request, so no attempt is added meanwhile. */
    @Query(value = """
            SELECT count(*) FROM mentor_attempt
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND request_id = :request
                AND state <> 'ENDED'
            """, nativeQuery = true)
    int liveAttempts(@Param("ws") long workspace, @Param("wp") long place, @Param("request") UUID request);

    /** Ends the request's attempts that have not ended, skipping any that another transition holds. */
    @Modifying
    @Query(value = """
            WITH live AS (
                SELECT id FROM mentor_attempt
                WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE'
                    AND request_id = :request AND state <> 'ENDED'
                FOR UPDATE SKIP LOCKED)
            UPDATE mentor_attempt t
            SET state = 'ENDED', end_reason = :reason, ended_at = CAST(:now AS timestamptz)
            FROM live WHERE t.id = live.id AND t.workspace_id = :ws AND t.work_place_id = :wp
                AND t.owner_kind = 'WORK_PLACE'
            """, nativeQuery = true)
    int endLiveOrSkip(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("request") UUID request,
            @Param("reason") String reason,
            @Param("now") Instant now);

    /**
     * Whether the attempt still holds this claim's lease at {@code now}, at its request's live version, on the route it
     * froze. The dispatch fence reads {@code now} after it holds the work place's lock, so the time is read after the
     * lock. It locks nothing.
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM mentor_attempt a
                JOIN mentor_request r ON r.work_place_id = a.work_place_id AND r.id = a.request_id
                WHERE a.workspace_id = :ws AND a.work_place_id = :wp AND a.owner_kind = 'WORK_PLACE'
                    AND r.owner_kind = 'WORK_PLACE' AND a.id = :attempt AND a.lease_epoch = :epoch
                    AND a.state = 'LEASED' AND a.leased_until > CAST(:now AS timestamptz)
                    AND a.deadline > CAST(:now AS timestamptz)
                    AND r.version = a.request_version AND r.state IN ('OPEN', 'RUNNING')
                    AND r.deadline > CAST(:now AS timestamptz)
                    AND a.route_model_catalog = :catalog AND a.route_model_id = :model
                    AND a.route_connection_id = :connection
                    AND a.route_payer = 'WORKSPACE' AND a.route_workspace_id = :ws)
            """, nativeQuery = true)
    boolean leaseLive(
            @Param("ws") long workspace,
            @Param("wp") long place,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("catalog") String catalog,
            @Param("model") long model,
            @Param("connection") long connection,
            @Param("now") Instant now);

    /** The request that an attempt answers. It locks nothing; it never changes after intake. */
    @Query(value = """
            SELECT request_id FROM mentor_attempt
            WHERE workspace_id = :ws AND work_place_id = :wp AND owner_kind = 'WORK_PLACE' AND id = :attempt
            """, nativeQuery = true)
    Optional<UUID> requestOfAttempt(
            @Param("ws") long workspace, @Param("wp") long place, @Param("attempt") UUID attempt);

    interface Place {
        long getWorkspace();

        long getWorkPlace();
    }
}
