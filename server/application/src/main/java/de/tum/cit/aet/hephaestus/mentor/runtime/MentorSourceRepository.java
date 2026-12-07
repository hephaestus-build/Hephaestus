package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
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
 * caller's transaction instead of waiting. The owner row waits, bounded by the caller's {@code lock_timeout}.
 */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
public interface MentorSourceRepository extends Repository<MentorSource, UUID> {
    /**
     * The workspace's own rows: its teams' questions and every Slack question, with every effect of the workspace,
     * locking the sources first as intake does. A person's app questions stay. Returns the sources erased.
     */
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

    /** A deletion from the person's own conversation, under the owner lock that the deletion holds. */
    @Modifying
    @Query(
            value =
                    "UPDATE mentor_owner SET personal_scope_epoch = personal_scope_epoch + 1 WHERE account_id = :account",
            nativeQuery = true)
    int raisePersonalScopeEpoch(@Param("account") long account);

    /** Bounds waits for a personal Stop without taking the account guard before the native identity locks. */
    @Query(value = "SELECT set_config('lock_timeout', '100ms', true)", nativeQuery = true)
    String boundPersonalStopLocks();

    /** The source of a request in the account's own app place, under the account's owner lock. */
    @Query(value = """
            SELECT s.id
            FROM mentor_source s
            JOIN mentor_request r ON r.account_id = s.account_id AND r.source_id = s.id
                AND r.owner_kind = 'PERSONAL' AND r.kind = 'MESSAGE' AND r.scope_authority = 'PERSONAL'
                AND r.audience_transport = 'APP'
            JOIN mentor_message m ON m.account_id = r.account_id AND m.request_id = r.id AND m.kind = 'QUESTION'
            JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id AND p.kind = 'APP'
                AND p.workspace_id IS NULL AND s.container_id = p.id::text AND r.audience_container_id = p.id::text
            WHERE s.account_id = :account AND s.owner_kind = 'PERSONAL' AND s.transport = 'APP'
                AND s.workspace_id IS NULL AND s.state = 'LIVE' AND r.id = :request
            FOR UPDATE OF s
            """, nativeQuery = true)
    Optional<UUID> lockPersonalAppSource(@Param("account") long account, @Param("request") UUID request);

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
     * An app question's source: no binding, and the workspace of its conversation, or none in the person's own. Its
     * container is the place, and its message id the client event id.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_source(id, account_id, transport, binding_id, workspace_id, container_id,
                native_message_id, producer, revision, state)
            VALUES (:id, :account, 'APP', NULL, :workspace, :container, :event, 'MENTOR', :revision, 'LIVE')
            """, nativeQuery = true)
    int insertAppSource(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("workspace") @Nullable Long workspace,
            @Param("container") String container,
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

    /** The listed requests that do not carry this fence yet, so that a replay fences each one once. */
    @Query(value = """
            SELECT id FROM mentor_request
             WHERE account_id = :account AND owner_kind = 'PERSONAL' AND id IN (:ids)
               AND delivery_fence IS DISTINCT FROM :fence
            """, nativeQuery = true)
    List<UUID> notFenced(
            @Param("account") long account, @Param("ids") Collection<UUID> ids, @Param("fence") String fence);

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
