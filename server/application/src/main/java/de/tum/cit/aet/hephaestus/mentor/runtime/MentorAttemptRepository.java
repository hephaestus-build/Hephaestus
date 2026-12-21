package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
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
 * The lease SQL of the mentor's attempts, on the database clock. Each statement names the account and locks one row
 * kind: the request before the attempt, in separate statements, as the dispatch grant and the commit take them. Claim
 * locks are {@code SKIP LOCKED}, so a claim never waits.
 *
 * <p>Deadlines: a claim and a renew cap a lease at its attempt's work deadline, and intake caps the work deadline at
 * the request's deadline. So a lease that still runs on the database clock also has both deadlines ahead of it. The
 * reads after the attempt lock ({@link #leaseLive}, {@link #observedOnRoute} and {@link #routeLive}) rely on this:
 * the lease time also covers the request deadline that a caller checked before a later lock wait.
 */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
public interface MentorAttemptRepository extends Repository<MentorAttempt, UUID> {
    /** The account's serialization row, or nothing while another transition holds it. */
    @Query(
            value = "SELECT account_id FROM mentor_owner WHERE account_id = :account FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<Long> lockOwnerOrSkip(@Param("account") long account);

    /**
     * The account's leases on its own questions that still run; the owner row is held, so no other claim of the account
     * changes them. A review's lease is not among them: its feedback for the work takes no room from the person.
     */
    @Query(value = """
            SELECT count(*) AS total, count(*) FILTER (WHERE work_class = 'BACKGROUND') AS background
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                AND r.kind <> 'REVIEW' AND a.state = 'LEASED' AND a.leased_until > clock_timestamp()
            """, nativeQuery = true)
    LiveLeases liveLeases(@Param("account") long account);

    /**
     * Attempts of the class that a claim may take, oldest first. A question waits while an earlier one of its place is
     * open, so each answer knows the answers before it. A message claim takes only questions outside a workspace: their
     * runner is the only one, and a Slack question is not its to end. It locks nothing; each claim checks again.
     */
    @Query(value = """
            SELECT a.id AS attempt, a.request_id AS request, a.request_version AS version
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL' AND a.work_class = :workClass AND a.deadline > clock_timestamp()
                AND (CAST(:kind AS varchar) IS NULL OR r.kind = CAST(:kind AS varchar))
                AND (CAST(:kind AS varchar) IS DISTINCT FROM 'MESSAGE'
                    OR (r.audience_transport = 'APP' AND r.scope_workspace_id IS NULL))
                AND ((a.state = 'QUEUED' AND a.due_at <= clock_timestamp())
                    OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp() AND a.claims < :maxClaims))
                AND r.state IN ('OPEN', 'RUNNING') AND r.version = a.request_version
                AND r.deadline > clock_timestamp()
                AND NOT EXISTS (
                    SELECT 1 FROM mentor_message q
                    JOIN mentor_message p ON p.place_id = q.place_id AND p.seq < q.seq AND p.kind = 'QUESTION'
                    JOIN mentor_request e ON e.account_id = p.account_id AND e.owner_kind = 'PERSONAL' AND e.id = p.request_id
                    WHERE q.account_id = a.account_id AND p.account_id = a.account_id AND q.request_id = r.id
                        AND q.kind = 'QUESTION' AND e.state IN ('OPEN', 'RUNNING'))
            ORDER BY a.due_at, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<Due> due(
            @Param("account") long account,
            @Param("workClass") String workClass,
            @Param("kind") @Nullable String kind,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit);

    /** The live request at this version, or nothing when it moved, settled, expired or is held by another claim. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND version = :version
                AND state IN ('OPEN', 'RUNNING')
                AND deadline > clock_timestamp()
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveRequestOrSkip(
            @Param("account") long account, @Param("request") UUID request, @Param("version") int version);

    /** Moves a queued attempt's due time on, with no lease and no claim; the claim holds the attempt's request. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET due_at = clock_timestamp() + make_interval(secs => :wait)
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt AND state = 'QUEUED'
            """, nativeQuery = true)
    int postpone(@Param("account") long account, @Param("attempt") UUID attempt, @Param("wait") double waitSeconds);

    /**
     * Leases a due attempt under a new epoch and token, capped at its work deadline, or nothing when another claim
     * holds it. A lapsed lease is taken again only while its claims last.
     */
    @Query(value = """
            WITH due AS (
                SELECT id FROM mentor_attempt
                WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt AND deadline > clock_timestamp()
                    AND ((state = 'QUEUED' AND due_at <= clock_timestamp())
                        OR (state = 'LEASED' AND leased_until <= clock_timestamp() AND claims < :maxClaims))
                FOR UPDATE SKIP LOCKED),
            leased AS (
                UPDATE mentor_attempt t
                SET state = 'LEASED', lease_epoch = t.lease_epoch + 1, lease_token = :token, claims = t.claims + 1,
                    leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), t.deadline)
                FROM due WHERE t.id = due.id AND t.account_id = :account AND t.owner_kind = 'PERSONAL'
                RETURNING t.lease_epoch AS epoch, t.leased_until AS leased_until)
            SELECT epoch, leased_until AS "leasedUntil" FROM leased
            """, nativeQuery = true)
    Optional<Leased> leaseOrSkip(
            @Param("account") long account,
            @Param("attempt") UUID attempt,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds,
            @Param("maxClaims") int maxClaims);

    /**
     * Ends the account's queued or lapsed attempts that a newer request version replaced, as {@code VERSION_STALE}. The
     * version only rises, so the request is read without a lock. A held lease fails its next dispatch check instead.
     */
    @Modifying
    @Query(value = """
            WITH stale AS (
                SELECT a.id FROM mentor_attempt a
                JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
                WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                    AND r.version > a.request_version
                    AND (a.state = 'QUEUED' OR (a.state = 'LEASED' AND a.leased_until <= clock_timestamp()))
                FOR UPDATE OF a SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = 'VERSION_STALE', ended_at = clock_timestamp()
            FROM stale WHERE t.id = stale.id AND t.account_id = :account AND t.owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int endStaleOrSkip(@Param("account") long account);

    /** Under the request lock that the claim holds. */
    @Modifying
    @Query(
            value =
                    "UPDATE mentor_request SET state = 'RUNNING' WHERE account_id = :account AND owner_kind = 'PERSONAL'"
                            + " AND id = :request"
                            + " AND state = 'OPEN'",
            nativeQuery = true)
    int markRunning(@Param("account") long account, @Param("request") UUID request);

    /**
     * The request that an attempt answers, with the audience and the scope that intake stored, and its question's
     * provider key. It locks nothing: intake writes none of these values after it opens the request, so the authority
     * recheck can run on them before the fence takes a lock. The fence then locks the provider store, the source, the
     * request and the attempt, in that order.
     */
    @Query(value = """
            SELECT a.request_id AS request, a.request_version AS version, r.source_id AS source,
                r.audience_transport AS "audienceTransport", r.audience_connection_id AS "audienceConnectionId",
                r.audience_container_id AS "audienceContainerId", r.audience_thread_root AS "audienceThreadRoot",
                r.scope_account_generation AS "scopeAccountGeneration", r.scope_reader_epoch AS "scopeReaderEpoch",
                r.scope_consent_epoch AS "scopeConsentEpoch", r.scope_authority AS "scopeAuthority",
                r.scope_workspace_id AS "scopeWorkspaceId", r.scope_workspace_generation AS "scopeWorkspaceGeneration",
                r.scope_binding_id AS "scopeBindingId", r.scope_binding_generation AS "scopeBindingGeneration",
                r.scope_native_actor_id AS "scopeNativeActorId", s.workspace_id AS "sourceWorkspaceId",
                s.container_id AS "sourceContainerId", s.native_message_id AS "sourceMessageId"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            JOIN mentor_source s ON s.account_id = r.account_id AND s.id = r.source_id
            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                AND s.owner_kind = 'PERSONAL'
                AND a.id = :attempt
            """, nativeQuery = true)
    Optional<DispatchTarget> dispatchTarget(@Param("account") long account, @Param("attempt") UUID attempt);

    /**
     * The question's source while it is live, held against an edit and a delete. A statement of its own, before the
     * request: workspace erasure locks sources first, so one statement that locks both could deadlock with it.
     */
    @Query(
            value =
                    "SELECT id AS \"sharedSource\" FROM mentor_source"
                            + " WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :source AND state = 'LIVE' FOR SHARE",
            nativeQuery = true)
    Optional<UUID> shareLiveSource(@Param("account") long account, @Param("source") UUID source);

    /**
     * The live request at this version, held against a Stop, an edit or a settle. Its question must still read as the
     * version admitted it: an edit that authority refused or the guard diverted moves the source's revision, not the
     * version. The caller holds the source, so its revision is the current one. A request without an admitted revision
     * matches nothing.
     */
    @Query(value = """
            SELECT r.id AS "sharedRequest"
            FROM mentor_request r
            JOIN mentor_source s ON s.account_id = r.account_id AND s.id = r.source_id
            WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND r.id = :request AND r.version = :version
                AND r.state IN ('OPEN', 'RUNNING') AND r.deadline > clock_timestamp()
                AND s.revision = r.admitted_revision AND s.owner_kind = 'PERSONAL'
            FOR SHARE OF r
            """, nativeQuery = true)
    Optional<UUID> shareLiveRequest(
            @Param("account") long account, @Param("request") UUID request, @Param("version") int version);

    /**
     * Whether the held attempt's lease and work deadline still run on the database clock on the credential's frozen
     * route, and its observation of the asker was bound at this epoch and is still fresh: nothing when the lease or the
     * route does not hold. The observation must name the request's reader epoch, and its readers must include the
     * asker. An observation stamped after the database clock is not fresh: an app clock that runs ahead would otherwise
     * keep it fresh past its window. Read after {@link #shareHeldLease}, which holds the attempt; the caller already
     * holds the request. It locks nothing. Deadlines: see the type.
     */
    @Query(value = """
            SELECT COALESCE(a.observed_epoch = a.lease_epoch
                    AND a.observed_at > clock_timestamp() - make_interval(secs => :fresh)
                    AND a.observed_at <= clock_timestamp()
                    AND a.observed_reader_epoch = r.scope_reader_epoch
                    AND r.scope_native_actor_id = ANY(a.observed_readers), false)
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            WHERE a.account_id = :#{#c.accountId()} AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                AND a.id = :#{#c.attemptId()}
                AND a.leased_until > clock_timestamp() AND a.deadline > clock_timestamp()
                AND a.route_model_catalog = :#{#c.catalog().name()} AND a.route_model_id = :#{#c.modelId()}
                AND a.route_connection_id = :#{#c.connectionId()}
                AND a.route_payer = :#{#c.payer().name()}
                AND a.route_workspace_id IS NOT DISTINCT FROM CAST(:#{#c.payerWorkspaceId()} AS bigint)
            """, nativeQuery = true)
    Optional<Boolean> observedOnRoute(@Param("c") AttemptCredential credential, @Param("fresh") double freshSeconds);

    /**
     * The personal attempt while the claim's epoch and token still hold it, shared until the transaction ends, against
     * a reclaim, a renew and the commit. It names only columns that a reclaim or an end changes: PostgreSQL rechecks a
     * row lock's conditions only on a row that changed while it waited, so a time condition here could pass for a lease
     * that lapsed during the wait. {@link #leaseLive}, {@link #observedOnRoute} and {@link #routeLive} read the time
     * after the lock.
     */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token AND state = 'LEASED'
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareHeldLease(
            @Param("account") long account,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    /**
     * Whether the held attempt's lease and work deadline still run on the database clock, and its request is live at the
     * attempt's version. A Stop or a settle ends the request. Read after {@link #shareHeldLease}; it locks nothing. The
     * caller does not hold the request, so it reads the request's state and version too. Deadlines: see the type.
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM mentor_attempt a
                JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
                WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL' AND a.id = :attempt
                    AND a.leased_until > clock_timestamp() AND a.deadline > clock_timestamp()
                    AND r.version = a.request_version AND r.state IN ('OPEN', 'RUNNING')
                    AND r.deadline > clock_timestamp())
            """, nativeQuery = true)
    boolean leaseLive(@Param("account") long account, @Param("attempt") UUID attempt);

    /**
     * Whether the held personal attempt runs on exactly this personal route: the person's purse pays, and the model,
     * connection, tier, price row and limits that admission froze are the route's, so a credential never bills the purse
     * for a workspace's attempt or for a route that admission did not freeze here. The frozen columns never change after
     * the freeze, so this reads them without a lock, after {@link #shareHeldLease}.
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM mentor_attempt
                WHERE account_id = :#{#r.accountId()} AND owner_kind = 'PERSONAL' AND id = :attempt
                    AND route_payer = 'PERSONAL_PURSE' AND route_model_catalog = 'INSTANCE'
                    AND route_model_id = :#{#r.modelId()}
                    AND route_connection_id = :#{#r.connectionId()} AND route_tier = :#{#r.tier().name()}
                    AND route_price_id = :#{#r.priceId()}
                    AND route_context_window_tokens = :#{#r.contextWindowTokens()}
                    AND route_max_output_tokens = :#{#r.maxOutputTokens()})
            """, nativeQuery = true)
    boolean heldOnPersonalRoute(@Param("attempt") UUID attempt, @Param("r") PersonalRoute route);

    /**
     * The personal attempt while the claim's epoch and token still hold it, held for {@link #renew}. As in {@link
     * #shareHeldLease}, it names no time condition: the update reads the time after this lock.
     */
    @Query(value = """
            SELECT id FROM mentor_attempt
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt
                AND lease_epoch = :epoch AND lease_token = :token AND state = 'LEASED'
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockHeldLease(
            @Param("account") long account,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    /**
     * Up to {@code limit} accounts with a question outside a workspace that a claim may take now, or that the control
     * pass must end, across every account, the one whose request ends first leading. IDs only: the caller binds each
     * account before it reads a row of it.
     */
    @Query(value = "SELECT public.mentor_questions_due(:limit)", nativeQuery = true)
    List<Long> questionsDue(@Param("limit") int limit);

    /** Extends a running lease, never past the work deadline. The caller holds the attempt ({@link #lockHeldLease}). */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET leased_until = LEAST(clock_timestamp() + make_interval(secs => :lease), deadline)
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt AND lease_epoch = :epoch AND lease_token = :token
                AND state = 'LEASED' AND leased_until > clock_timestamp() AND deadline > clock_timestamp()
            """, nativeQuery = true)
    int renew(
            @Param("account") long account,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token,
            @Param("lease") double leaseSeconds);

    /**
     * The account's live requests that a precedence rule ends, with the rule's request reason: the request deadline
     * passed, its current attempt's work deadline passed, or that attempt's lease lapsed with no claim left. A request
     * version has at most one attempt. Each rule stays true once it holds: no transition moves a deadline, and neither
     * a claim nor a renew takes a lapsed lease that has no claim left. A renew that extended the lease before it lapsed
     * can still commit after a read without a lock, so only {@link #overdueHeld} decides.
     */
    String OVERDUE = """
            SELECT r.id AS request, r.version AS version,
                CASE WHEN r.deadline <= clock_timestamp() THEN 'DEADLINE_PASSED'
                    WHEN a.deadline <= clock_timestamp() THEN 'TIMED_OUT'
                    ELSE 'ATTEMPTS_EXHAUSTED' END AS reason,
                a.id AS attempt, a.lease_epoch AS epoch, e.workspace_id AS workspace
            FROM mentor_request r
            LEFT JOIN mentor_attempt a ON a.account_id = r.account_id AND a.request_id = r.id
                AND a.request_version = r.version AND a.owner_kind = 'PERSONAL' AND a.state <> 'ENDED'
            LEFT JOIN mentor_event e ON e.account_id = r.account_id AND e.id = r.event_id
                AND e.owner_kind = 'PERSONAL'
            WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND r.state IN ('OPEN', 'RUNNING')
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
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("maxClaims") int maxClaims,
            @Param("limit") int limit);

    /**
     * The request's precedence rule ({@link #OVERDUE}) at this version, or nothing when no rule holds. Read after
     * {@link #lockLiveOrSkip}: a claim, a renew and a commit hold the request before the attempt, so none of them is
     * still running, and this statement reads the time after the lock.
     */
    @Query(value = OVERDUE + """
                AND r.id = :request AND r.version = :version
            """, nativeQuery = true)
    Optional<Overdue> overdueHeld(
            @Param("account") long account,
            @Param("request") UUID request,
            @Param("version") int version,
            @Param("maxClaims") int maxClaims);

    /**
     * The live request at the version that the overdue read saw, or nothing when it settled, moved to a new version or
     * another transition holds it: a new version's attempt is not the one whose time ran out.
     */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND version = :version
                AND state IN ('OPEN', 'RUNNING')
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockLiveOrSkip(
            @Param("account") long account, @Param("request") UUID request, @Param("version") int version);

    /** The request's attempts that have not ended. The caller holds the request, so no attempt is added meanwhile. */
    @Query(value = """
            SELECT count(*) FROM mentor_attempt
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND request_id = :request AND state <> 'ENDED'
            """, nativeQuery = true)
    int liveAttempts(@Param("account") long account, @Param("request") UUID request);

    /** Ends the request's attempts that have not ended, skipping any that another transition holds. */
    @Modifying
    @Query(value = """
            WITH live AS (
                SELECT id FROM mentor_attempt
                WHERE account_id = :account AND owner_kind = 'PERSONAL' AND request_id = :request AND state <> 'ENDED'
                FOR UPDATE SKIP LOCKED)
            UPDATE mentor_attempt t SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            FROM live WHERE t.id = live.id AND t.account_id = :account AND t.owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int endLiveOrSkip(@Param("account") long account, @Param("request") UUID request, @Param("reason") String reason);

    /** Ends the request's attempts that have not ended, and waits for one that a grant or a renew holds. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND request_id = :request AND state <> 'ENDED'
            """, nativeQuery = true)
    int endLive(@Param("account") long account, @Param("request") UUID request, @Param("reason") String reason);

    /**
     * Settles the live request that the caller holds. A review request records its decision's codes, and {@code
     * NOT_RUN} for each outcome that no decision names; a message request has no outcome columns.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET state = :state, end_reason = :reason, settled_at = clock_timestamp(),
                work_outcome = CASE WHEN kind = 'REVIEW'
                    THEN COALESCE(CAST(:#{#d?.work()?.name()} AS varchar), 'NOT_RUN') END,
                advice_outcome = CASE WHEN kind = 'REVIEW'
                    THEN COALESCE(CAST(:#{#d?.advice()?.name()} AS varchar), 'NOT_RUN') END,
                contact_outcome = CASE WHEN kind = 'REVIEW'
                    THEN COALESCE(CAST(:#{#d?.contact()?.name()} AS varchar), 'NOT_RUN') END,
                work_refusal = CASE WHEN kind = 'REVIEW' THEN CAST(:#{#d?.workRefusal()?.name()} AS varchar) END
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND state IN ('OPEN', 'RUNNING')
            """, nativeQuery = true)
    int settle(
            @Param("account") long account,
            @Param("request") UUID request,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("d") @Nullable ReviewDecision decision);

    /**
     * Stores the work's outcome on a live review request that has none, before the request settles. The caller holds the
     * request and its attempt.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
            SET work_outcome = :#{#d.work().name()},
                work_refusal = CAST(:#{#d.workRefusal()?.name()} AS varchar)
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND kind = 'REVIEW'
                AND state IN ('OPEN', 'RUNNING') AND work_outcome IS NULL
            """, nativeQuery = true)
    int keepWork(@Param("account") long account, @Param("request") UUID request, @Param("d") ReviewDecision decision);

    /** The account's serialization row, waited for: a commit serializes with the account's claims. */
    @Query(value = "SELECT account_id FROM mentor_owner WHERE account_id = :account FOR UPDATE", nativeQuery = true)
    Optional<Long> lockOwner(@Param("account") long account);

    /** The request, whatever its state, held against every other transition. */
    @Query(value = """
            SELECT id FROM mentor_request WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockRequest(@Param("account") long account, @Param("request") UUID request);

    /** The request, whatever its state, held against a settle while the caller checks it. */
    @Query(value = """
            SELECT id FROM mentor_request WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareRequest(@Param("account") long account, @Param("request") UUID request);

    /** The attempt, whatever its state; the caller already holds its request. */
    @Query(value = """
            SELECT id FROM mentor_attempt WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :attempt
            FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockAttempt(@Param("account") long account, @Param("attempt") UUID attempt);

    /**
     * Whether the lease still holds the attempt, and where its request stands, read at the database's time now. The
     * caller holds both rows, so only the clock can change the answer.
     */
    @Query(value = """
            SELECT (a.state = 'LEASED' AND a.lease_epoch = :epoch AND a.lease_token = :token
                    AND a.leased_until > clock_timestamp() AND a.deadline > clock_timestamp()) AS held,
                r.state IN ('OPEN', 'RUNNING') AS live, r.version = a.request_version AS current,
                r.state AS "requestState"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                AND a.id = :attempt
            """, nativeQuery = true)
    Held held(
            @Param("account") long account,
            @Param("attempt") UUID attempt,
            @Param("epoch") long epoch,
            @Param("token") UUID token);

    @Query("SELECT r FROM MentorRequest r WHERE r.accountId = :account AND r.ownerKind = :kind AND r.id = :id")
    Optional<MentorRequest> requestOf(
            @Param("account") long account, @Param("kind") OwnerKind kind, @Param("id") UUID id);

    @Query("SELECT a FROM MentorAttempt a WHERE a.accountId = :account AND a.ownerKind = :kind AND a.id = :id")
    Optional<MentorAttempt> attemptOf(
            @Param("account") long account, @Param("kind") OwnerKind kind, @Param("id") UUID id);

    /** Freezes the admitted route on the held attempt, once: a reclaim keeps the route that an earlier claim froze. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET route_payer = :#{#r.payer().name()},
                route_workspace_id = CAST(:#{#r.workspaceId()} AS bigint),
                route_model_catalog = :#{#r.catalog().name()}, route_model_id = :#{#r.modelId()},
                route_connection_id = :#{#r.connectionId()},
                route_tier = CAST(:#{#r.personal()?.tier()?.name()} AS varchar),
                route_price_id = CAST(:#{#r.personal()?.priceId()} AS bigint),
                route_context_window_tokens = CAST(:#{#r.personal()?.contextWindowTokens()} AS integer),
                route_max_output_tokens = CAST(:#{#r.personal()?.maxOutputTokens()} AS integer)
            WHERE account_id = :#{#l.accountId()} AND owner_kind = 'PERSONAL' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
                AND route_payer IS NULL
            """, nativeQuery = true)
    int freeze(@Param("l") AttemptLease lease, @Param("r") FrozenRoute route);

    /** Ends the attempt that the lease holds; the caller holds the attempt. */
    @Modifying
    @Query(value = """
            UPDATE mentor_attempt SET state = 'ENDED', end_reason = :reason, ended_at = clock_timestamp()
            WHERE account_id = :#{#l.accountId()} AND owner_kind = 'PERSONAL' AND id = :#{#l.attemptId()}
                AND lease_epoch = :#{#l.leaseEpoch()} AND lease_token = :#{#l.leaseToken()} AND state = 'LEASED'
            """, nativeQuery = true)
    int endHeld(@Param("l") AttemptLease lease, @Param("reason") String reason);

    /**
     * The request and its workspace, read without locks. A question names its workspace through its source or its scope,
     * a review request on the request itself. Neither changes after intake.
     */
    @Query(value = """
            SELECT a.request_id AS request, a.request_version AS version, r.kind AS kind,
                COALESCE(s.workspace_id, r.workspace_id, r.scope_workspace_id) AS "workspaceId"
            FROM mentor_attempt a
            JOIN mentor_request r ON r.account_id = a.account_id AND r.id = a.request_id
            LEFT JOIN mentor_source s ON s.account_id = r.account_id AND s.id = r.source_id AND s.owner_kind = 'PERSONAL'
            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL'
                AND a.id = :attempt
            """, nativeQuery = true)
    Optional<Answers> answers(@Param("account") long account, @Param("attempt") UUID attempt);

    /** The live request at this version, held against a settle. A review request has no source to check. */
    @Query(value = """
            SELECT id FROM mentor_request
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND version = :version
                AND kind = 'REVIEW' AND state IN ('OPEN', 'RUNNING') AND deadline > clock_timestamp()
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareLiveReview(
            @Param("account") long account, @Param("request") UUID request, @Param("version") int version);

    /**
     * Whether the held attempt's lease and work deadline still run on the database clock on the credential's frozen
     * route. Read after {@link #shareHeldLease} and the caller's last lock; it locks nothing. Deadlines: see the type.
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM mentor_attempt
                WHERE account_id = :#{#c.accountId()} AND owner_kind = 'PERSONAL' AND id = :#{#c.attemptId()}
                    AND leased_until > clock_timestamp() AND deadline > clock_timestamp()
                    AND route_model_catalog = :#{#c.catalog().name()} AND route_model_id = :#{#c.modelId()}
                    AND route_connection_id = :#{#c.connectionId()}
                    AND route_payer = :#{#c.payer().name()}
                    AND route_workspace_id IS NOT DISTINCT FROM CAST(:#{#c.payerWorkspaceId()} AS bigint))
            """, nativeQuery = true)
    boolean routeLive(@Param("c") AttemptCredential credential);

    interface Held {
        boolean getHeld();

        boolean getLive();

        boolean getCurrent();

        String getRequestState();
    }

    interface Answers {
        UUID getRequest();

        int getVersion();

        String getKind();

        /** None for a question that its person asked outside a workspace. */
        @Nullable
        Long getWorkspaceId();
    }

    interface LiveLeases {
        long getTotal();

        long getBackground();
    }

    interface Due {
        UUID getAttempt();

        UUID getRequest();

        int getVersion();
    }

    interface Overdue {
        UUID getRequest();

        int getVersion();

        String getReason();

        /** The live attempt, which a request that expired before any claim can lack. */
        @Nullable
        UUID getAttempt();

        @Nullable
        Long getEpoch();

        /** The workspace of the review that the request answers; a question has none. */
        @Nullable
        Long getWorkspace();
    }

    interface Leased {
        long getEpoch();

        Instant getLeasedUntil();
    }

    interface DispatchTarget extends ScopeColumns {
        UUID getRequest();

        int getVersion();

        UUID getSource();

        long getSourceWorkspaceId();

        String getSourceContainerId();

        String getSourceMessageId();

        String getAudienceTransport();

        @Nullable
        Long getAudienceConnectionId();

        String getAudienceContainerId();

        @Nullable
        String getAudienceThreadRoot();
    }
}
