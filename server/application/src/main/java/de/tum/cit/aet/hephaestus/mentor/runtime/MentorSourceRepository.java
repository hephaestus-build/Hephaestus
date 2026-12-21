package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The SQL of the mentor's rows, which are account-owned under row-level security: each statement names the account or
 * runs as the owner. Only {@link MentorIntake} writes them; the locks are {@code NOWAIT}, so a held row fails the
 * caller's transaction instead of waiting. The owner row waits, bounded by the caller's {@code lock_timeout}. A member's
 * question in a team review's discussion is the team's: its statements name the team's workspace and run with the
 * team bound, under the team's owner row.
 */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
public interface MentorSourceRepository extends Repository<MentorSource, UUID> {
    /** Every owner's rows of the workspace, effects too, locking the sources first as intake does. Returns the sources erased. */
    @Query(value = "SELECT public.mentor_erase_workspace(:workspaceId)", nativeQuery = true)
    int eraseWorkspace(@Param("workspaceId") long workspaceId);

    /** Every account's Slack questions and Slack effects of the workspace, as {@link #eraseWorkspace} erases them. A team's app rows stay. */
    @Query(value = "SELECT public.mentor_erase_slack(:workspaceId)", nativeQuery = true)
    int eraseSlack(@Param("workspaceId") long workspaceId);

    /** The owner of one canonical message, before any owner is bound. */
    @Query(value = "SELECT public.mentor_source_owner(:binding, :container, :message)", nativeQuery = true)
    @Nullable
    Long owner(@Param("binding") long binding, @Param("container") String container, @Param("message") String message);

    /** The account's serialization row; it exists from the account's first admitted question. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_owner(account_id, created_at) VALUES (:account, clock_timestamp())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertOwner(@Param("account") long account);

    /**
     * Serializes the account's commitment and control transitions. It waits, bounded by the receive transaction's
     * {@code lock_timeout}, because every transition of the account takes it first and holds it briefly.
     */
    @Query(value = "SELECT account_id FROM mentor_owner WHERE account_id = :account FOR UPDATE", nativeQuery = true)
    Optional<Long> lockOwner(@Param("account") long account);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id, producer,
                revision, state)
            VALUES (:#{#s.id()}, :#{#s.account()}, :#{#s.binding()}, :#{#s.workspace()}, :#{#s.container()},
                :#{#s.message()}, :#{#s.producer()}, :#{#s.revision()}, :#{#s.state()})
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertSource(@Param("s") NewSource s);

    /**
     * The source of a question that a person asks in the app outside a workspace: no binding and no workspace. Its
     * container is the person's place, its message the client event id.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_source(id, account_id, transport, container_id, native_message_id, producer, revision, state)
            VALUES (:id, :account, 'APP', :place, :event, 'MENTOR', :revision, 'LIVE')
            """, nativeQuery = true)
    int insertAppSource(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("place") String place,
            @Param("event") String clientEventId,
            @Param("revision") String revision);

    @Query(value = """
            SELECT s.id AS id, s.producer AS producer, s.state AS state, s.revision AS revision
            FROM mentor_source s
            WHERE s.account_id = :account AND s.owner_kind = 'PERSONAL' AND s.binding_id = :binding
                AND s.container_id = :container AND s.native_message_id = :message
            FOR UPDATE OF s NOWAIT
            """, nativeQuery = true)
    Optional<LockedSource> lockSource(
            @Param("account") long account,
            @Param("binding") long binding,
            @Param("container") String container,
            @Param("message") String message);

    /**
     * The source's request, locked after the source in a statement of its own: its snapshot then shows a request that
     * a create committed before the source lock was granted.
     */
    @Query(value = """
            SELECT r.id AS id, r.state AS state, r.version AS version FROM mentor_request r
            WHERE r.source_id = :source AND r.account_id = :account AND r.owner_kind = 'PERSONAL'
            FOR UPDATE NOWAIT
            """, nativeQuery = true)
    Optional<LockedRequest> lockRequest(@Param("source") UUID source, @Param("account") long account);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, request_id,
                disposition, reason, source_ref, occurred_at, received_at)
            VALUES (:#{#e.id()}, :#{#e.account()}, :#{#e.binding()}, :#{#e.event()}, :#{#e.kind()}, :#{#e.source()},
                :#{#e.request()}, :#{#e.disposition()}, :#{#e.reason()}, :#{#e.sourceRef()}, :#{#e.occurred()},
                :#{#e.received()})
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertEvent(@Param("e") NewEvent e);

    /** Opens version 1. The authority columns are those of the stamp's {@code AuthorityScope}; the others are NULL. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                audience_connection_id, audience_container_id, audience_thread_root, scope_account_generation,
                scope_reader_epoch, scope_consent_epoch, scope_authority, scope_workspace_id, scope_workspace_generation,
                scope_binding_id, scope_binding_generation, scope_native_actor_id, opened_at, deadline,
                admitted_revision, admitted_source_ref, delivery_generation)
            VALUES (:#{#r.id()}, :#{#r.account()}, :#{#r.source()}, 1, 'OPEN', :#{#r.transport()},
                :#{#r.connection()}, :#{#r.container()}, :#{#r.threadRoot()},
                :#{#r.accountGeneration()}, :#{#r.readerEpoch()}, :#{#r.consentEpoch()}, :#{#r.authority()},
                :#{#r.workspace()}, :#{#r.workspaceGeneration()},
                :#{#r.binding()}, :#{#r.bindingGeneration()},
                :#{#r.actor()}, :#{#r.opened()}, :#{#r.deadline()},
                :#{#r.admittedRevision()}, :#{#r.admittedSourceRef()}, 0)
            """, nativeQuery = true)
    int openRequest(@Param("r") OpenedRequest r);

    /** Raises the version and moves the admitted pins to the edit. */
    @Modifying
    @Query(value = """
            UPDATE mentor_request SET version = version + 1, admitted_revision = :revision, admitted_source_ref = :ref
            WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int revise(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("revision") String revision,
            @Param("ref") String sourceRef);

    /**
     * Fences the request's delivery, and stops it when it is still live. A settled request keeps its terminal state:
     * only its unsent effects are fenced.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_request
               SET delivery_generation = delivery_generation + 1, delivery_fence = :fence,
                   end_reason = CASE WHEN state IN ('OPEN', 'RUNNING') THEN :fence ELSE end_reason END,
                   settled_at = CASE WHEN state IN ('OPEN', 'RUNNING') THEN clock_timestamp() ELSE settled_at END,
                   state = CASE WHEN state IN ('OPEN', 'RUNNING') THEN 'STOPPED' ELSE state END
             WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int stop(@Param("id") UUID id, @Param("account") long account, @Param("fence") String fence);

    /** Fences the request's delivery without changing its state. */
    @Modifying
    @Query(value = """
            UPDATE mentor_request SET delivery_generation = delivery_generation + 1, delivery_fence = :fence
             WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int fenceDelivery(@Param("id") UUID id, @Param("account") long account, @Param("fence") String fence);

    /**
     * Queues a question's attempt for the request's current version, due now. Its work budget is capped by the
     * request's deadline. A new row only: the version is raised under the request lock that the caller holds.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at)
            SELECT :id, r.account_id, r.id, r.version, 'INTERACTIVE', 'QUEUED', 0, 0, clock_timestamp(),
                LEAST(r.deadline, clock_timestamp() + make_interval(secs => :budget)), clock_timestamp()
            FROM mentor_request r WHERE r.id = :request AND r.account_id = :account AND r.owner_kind = 'PERSONAL'
            """, nativeQuery = true)
    int queueAttempt(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("request") UUID request,
            @Param("budget") double budgetSeconds);

    /** The source that a member's team question already has, found by its thread and message. */
    @Query(value = """
            SELECT s.id AS id, s.account_id AS asker FROM mentor_source s
            WHERE s.workspace_id = :workspace AND s.team_id = :team AND s.owner_kind = 'TEAM' AND s.transport = 'APP'
                AND s.container_id = :thread AND s.native_message_id = :message
            """, nativeQuery = true)
    Optional<TeamSource> findTeamSource(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("thread") String thread,
            @Param("message") String message);

    /** The asker's questions to the team that can still be answered at {@code now}. */
    @Query(value = """
            SELECT count(*) FROM mentor_request
            WHERE workspace_id = :workspace AND team_id = :team AND owner_kind = 'TEAM' AND kind = 'MESSAGE'
                AND account_id = :asker AND state IN ('OPEN', 'RUNNING') AND deadline > :now
            """, nativeQuery = true)
    long waitingTeamQuestions(
            @Param("workspace") long workspace,
            @Param("team") UUID team,
            @Param("asker") long asker,
            @Param("now") Instant now);

    /** A member's question to the team: the team owns it, the asker is named on it, and so is the asked review. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer, revision,
                state, transport, owner_kind, team_id, review_id)
            VALUES (:#{#q.source()}, :#{#q.asker()}, :#{#q.workspace()}, :#{#q.thread()}, :#{#q.message()}, 'MENTOR',
                '1', 'LIVE', 'APP', 'TEAM', :#{#q.team()}, :#{#q.review()})
            """, nativeQuery = true)
    int insertTeamSource(@Param("q") TeamQuestion q);

    /**
     * Opens version 1 of a team question's request, with the asker's stamp. The audience is the app; its container is
     * the thread.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                owner_kind, team_id, workspace_id, review_id)
            VALUES (:#{#q.request()}, :#{#q.asker()}, :#{#q.source()}, 1, 'OPEN', 'APP', :#{#q.thread()},
                :#{#q.accountGeneration()}, :#{#q.readerEpoch()}, :#{#q.consentEpoch()},
                'PERSONAL', :#{#q.opened()}, :#{#q.deadline()}, '1', :#{#q.sourceRef()}, 0, 'TEAM', :#{#q.team()},
                :#{#q.workspace()}, :#{#q.review()})
            """, nativeQuery = true)
    int openTeamRequest(@Param("q") TeamQuestion q);

    /** Queues a team question's interactive attempt, due when it opened, its work budget capped by its deadline. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
            SELECT :attempt, r.account_id, r.id, r.version, 'INTERACTIVE', 'QUEUED', 0, 0, r.opened_at,
                LEAST(r.deadline, r.opened_at + make_interval(secs => :budget)), r.opened_at, 'TEAM', r.team_id,
                r.workspace_id
            FROM mentor_request r
            WHERE r.id = :#{#q.request()} AND r.workspace_id = :#{#q.workspace()} AND r.team_id = :#{#q.team()}
                AND r.owner_kind = 'TEAM'
            """, nativeQuery = true)
    int queueTeamAttempt(
            @Param("attempt") UUID attempt, @Param("q") TeamQuestion q, @Param("budget") double budgetSeconds);

    @Modifying
    @Query(
            value = "UPDATE mentor_source SET state = 'DELETED' WHERE id = :id AND account_id = :account"
                    + " AND owner_kind = 'PERSONAL'",
            nativeQuery = true)
    int markDeleted(@Param("id") UUID id, @Param("account") long account);

    @Modifying
    @Query(
            value = "UPDATE mentor_source SET revision = :revision WHERE id = :id AND account_id = :account"
                    + " AND owner_kind = 'PERSONAL'",
            nativeQuery = true)
    int raiseRevision(@Param("id") UUID id, @Param("account") long account, @Param("revision") String revision);

    @Modifying
    @Query(
            value = "UPDATE mentor_event SET request_id = :request WHERE id = :id AND account_id = :account"
                    + " AND owner_kind = 'PERSONAL'",
            nativeQuery = true)
    int linkRequest(@Param("id") UUID id, @Param("account") long account, @Param("request") UUID request);

    interface LockedSource {
        UUID getId();

        String getProducer();

        String getState();

        String getRevision();
    }

    interface LockedRequest {
        UUID getId();

        String getState();

        int getVersion();
    }

    interface TeamSource {
        UUID getId();

        long getAsker();
    }

    /**
     * The rows of a member's question in a team review's discussion: its source, its request and its attempt. The
     * stamp's epochs are the asker's.
     *
     * @param thread the discussion's thread, the audience's container
     * @param message the member's message, the source's native message
     */
    record TeamQuestion(
            UUID source,
            UUID request,
            long asker,
            long workspace,
            UUID team,
            UUID review,
            String thread,
            String message,
            long accountGeneration,
            long readerEpoch,
            long consentEpoch,
            Instant opened,
            Instant deadline,
            String sourceRef) {}

    record NewSource(
            UUID id,
            long account,
            long binding,
            long workspace,
            String container,
            String message,
            String producer,
            String revision,
            String state) {}

    record NewEvent(
            UUID id,
            long account,
            long binding,
            String event,
            String kind,
            UUID source,
            @Nullable UUID request,
            String disposition,
            @Nullable String reason,
            String sourceRef,
            Instant occurred,
            Instant received) {}

    record OpenedRequest(
            UUID id,
            long account,
            UUID source,
            String transport,
            @Nullable Long connection,
            String container,
            @Nullable String threadRoot,
            long accountGeneration,
            long readerEpoch,
            long consentEpoch,
            String authority,
            @Nullable Long workspace,
            @Nullable Long workspaceGeneration,
            @Nullable Long binding,
            @Nullable Long bindingGeneration,
            @Nullable String actor,
            Instant opened,
            Instant deadline,
            String admittedRevision,
            String admittedSourceRef) {}
}
