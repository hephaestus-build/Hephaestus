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

/**
 * The review intake's SQL: it opens a sealed review's request and attempt, or records why it opened none. Row-level
 * security scopes every statement but the owner and due lists to the bound account. Its locks are
 * {@code SKIP LOCKED}, so the pass never waits.
 */
@WorkspaceAgnostic(
        "The mentor's rows are owned by an account or a team; row-level security scopes them to the bound owner")
interface MentorReviewRepository extends Repository<MentorEvent, UUID> {
    /**
     * The accounts after {@code after}, in id order, with a sealed review that waits for intake or a live review request.
     * IDs only: the caller binds each account before it reads a row of it.
     */
    @Query(value = "SELECT public.mentor_review_owners(:after, :limit)", nativeQuery = true)
    List<Long> owners(@Param("after") long after, @Param("limit") int limit);

    /**
     * Up to {@code limit} accounts with a review attempt that a claim may take now, the one whose request ends first
     * leading, across every account. An account with a due attempt is listed also while another of its attempts runs.
     * IDs only: the caller binds each account before it reads a row of it.
     */
    @Query(value = "SELECT public.mentor_review_due(:limit, :maxClaims)", nativeQuery = true)
    List<Long> due(@Param("limit") int limit, @Param("maxClaims") int maxClaims);

    /** The account's serialization row; a review-only account gets it at its first intake. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_owner(account_id, created_at) VALUES (:account, clock_timestamp())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertOwner(@Param("account") long account);

    @Query(
            value = "SELECT account_id FROM mentor_owner WHERE account_id = :account FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<Long> lockOwnerOrSkip(@Param("account") long account);

    /** The account's sealed reviews that wait for intake, oldest first, each held against a second pass. */
    @Query(value = """
            SELECT id, workspace_id AS "workspaceId", review_id AS "reviewId", job_id AS "jobId",
                admission_digest AS "admissionDigest",
                occurred_at + make_interval(secs => :lifetime) <= clock_timestamp() AS expired
            FROM mentor_event
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND kind = 'REVIEW_SEALED'
                AND disposition = 'PENDING'
            ORDER BY occurred_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Pending> lockPendingOrSkip(
            @Param("account") long account, @Param("lifetime") double lifetimeSeconds, @Param("limit") int limit);

    /** Request v1 of a sealed review, due by the end of its lifetime from the seal. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline)
            SELECT :request, e.account_id, 'REVIEW', e.id, e.review_id, e.workspace_id, 1, 'OPEN', clock_timestamp(),
                e.occurred_at + make_interval(secs => :lifetime)
            FROM mentor_event e
            WHERE e.id = :event AND e.account_id = :account AND e.owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int openRequest(
            @Param("request") UUID request,
            @Param("event") UUID event,
            @Param("account") long account,
            @Param("lifetime") double lifetimeSeconds);

    /** The request's one background attempt, due now, with the request's deadline as its work deadline. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at)
            SELECT :id, r.account_id, r.id, r.version, 'BACKGROUND', 'QUEUED', 0, 0, clock_timestamp(), r.deadline,
                clock_timestamp()
            FROM mentor_request r WHERE r.id = :request AND r.account_id = :account AND r.owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int queueAttempt(@Param("id") UUID id, @Param("request") UUID request, @Param("account") long account);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'OPENED', request_id = :request
            WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL' AND disposition = 'PENDING'
            """, nativeQuery = true)
    int markOpened(@Param("id") UUID id, @Param("account") long account, @Param("request") UUID request);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'RECORDED', reason = :reason
            WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL' AND disposition = 'PENDING'
            """, nativeQuery = true)
    int record(@Param("id") UUID id, @Param("account") long account, @Param("reason") String reason);

    /** {@link #lockPendingOrSkip} for a project team's sealed reviews, which name no account. */
    @Query(value = """
            SELECT id, workspace_id AS "workspaceId", review_id AS "reviewId", job_id AS "jobId",
                admission_digest AS "admissionDigest",
                occurred_at + make_interval(secs => :lifetime) <= clock_timestamp() AS expired
            FROM mentor_event
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND kind = 'REVIEW_SEALED'
                AND disposition = 'PENDING'
            ORDER BY occurred_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Pending> lockPendingTeamOrSkip(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("lifetime") double lifetimeSeconds,
            @Param("limit") int limit);

    /** {@link #openRequest} for a team's sealed review. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind, team_id)
            SELECT :request, NULL, 'REVIEW', e.id, e.review_id, e.workspace_id, 1, 'OPEN', clock_timestamp(),
                e.occurred_at + make_interval(secs => :lifetime), 'TEAM', e.team_id
            FROM mentor_event e
            WHERE e.id = :event AND e.workspace_id = :workspace AND e.team_id = :team AND e.owner_kind = 'TEAM'
            """, nativeQuery = true)
    int openTeamRequest(
            @Param("request") UUID request,
            @Param("event") UUID event,
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("lifetime") double lifetimeSeconds);

    /** {@link #queueAttempt} for a team's request. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
            SELECT :id, NULL, r.id, r.version, 'BACKGROUND', 'QUEUED', 0, 0, clock_timestamp(), r.deadline,
                clock_timestamp(), 'TEAM', r.team_id, r.workspace_id
            FROM mentor_request r
            WHERE r.id = :request AND r.workspace_id = :workspace AND r.team_id = :team AND r.owner_kind = 'TEAM'
            """, nativeQuery = true)
    int queueTeamAttempt(
            @Param("id") UUID id,
            @Param("request") UUID request,
            @Param("workspace") long workspace,
            @Param("team") UUID team);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'OPENED', request_id = :request
            WHERE id = :id AND workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int markTeamOpened(
            @Param("id") UUID id,
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("request") UUID request);

    @Modifying
    @Query(value = """
            UPDATE mentor_event SET disposition = 'RECORDED', reason = :reason
            WHERE id = :id AND workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM'
                AND disposition = 'PENDING'
            """, nativeQuery = true)
    int recordTeam(
            @Param("id") UUID id,
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("reason") String reason);

    /** The sealed review that a review request answers: its event's own job and admission. It locks nothing. */
    @Query(value = """
            SELECT e.workspace_id AS "workspaceId", e.review_id AS "reviewId", e.job_id AS "jobId",
                e.admission_digest AS "admissionDigest"
            FROM mentor_request r
            JOIN mentor_event e ON e.account_id = r.account_id AND e.id = r.event_id
            WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND e.owner_kind = 'PERSONAL'
                AND r.id = :request AND r.kind = 'REVIEW'
            """, nativeQuery = true)
    Optional<Sealed> sealedOf(@Param("account") long account, @Param("request") UUID request);

    /** Whether a review request has its work outcome stored. It locks nothing. */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM mentor_request
                WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id = :request AND kind = 'REVIEW'
                    AND work_outcome IS NOT NULL)
            """, nativeQuery = true)
    boolean workKept(@Param("account") long account, @Param("request") UUID request);

    /** As {@link #sealedOf}, for a project team's review request. It locks nothing. */
    @Query(value = """
            SELECT e.workspace_id AS "workspaceId", e.review_id AS "reviewId", e.job_id AS "jobId",
                e.admission_digest AS "admissionDigest"
            FROM mentor_request r
            JOIN mentor_event e ON e.id = r.event_id AND e.workspace_id = r.workspace_id AND e.team_id = r.team_id
            WHERE r.workspace_id = :workspace AND r.team_id = :team AND r.owner_kind = 'TEAM' AND e.owner_kind = 'TEAM'
                AND r.id = :request AND r.kind = 'REVIEW'
            """, nativeQuery = true)
    Optional<Sealed> sealedOfTeam(
            @Param("workspace") long workspace, @Param("team") UUID team, @Param("request") UUID request);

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
