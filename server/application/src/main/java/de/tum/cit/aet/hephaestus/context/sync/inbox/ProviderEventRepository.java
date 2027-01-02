package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.connections.integrations.OpenProviderEvents;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every write of an event is a conditional statement on the database clock. A write of a lease holder names its epoch
 * and changes nothing under another one. {@code clock_timestamp()} rather than {@code now()}: a lease is compared with
 * the time of the statement, not with the start of a transaction that may have waited for a lock.
 */
@Transactional(readOnly = true)
interface ProviderEventRepository extends Repository<ProviderEventRow, Long>, OpenProviderEvents {

    /**
     * True for an event {@code e} that only removes, which is handled also while its workspace or connection is paused. It has the scope that
     * {@link ProviderEventStore} gives such an event alone.
     */
    String ONLY_REMOVES = "e.scope_key = e.workspace_id || ':' || regexp_replace(e.subject, '[^.]*$', 'removal')";

    /** True for an event {@code e} whose connection an admin paused. */
    String CONNECTION_PAUSED =
            "EXISTS (SELECT 1 FROM connection p WHERE p.id = e.connection_id AND p.paused_at IS NOT NULL)";

    /** {@link #CONNECTION_PAUSED} for an older event {@code o} of the scope. */
    String OLDER_CONNECTION_PAUSED =
            "EXISTS (SELECT 1 FROM connection p WHERE p.id = o.connection_id AND p.paused_at IS NOT NULL)";

    /**
     * True for an event {@code e} that waits for the resume of its workspace, row {@code w} of workspace_standing, or of
     * its connection.
     */
    String WAITS_FOR_RESUME = "((w.paused OR " + CONNECTION_PAUSED + ") AND NOT (" + ONLY_REMOVES + "))";

    /**
     * Each active connection whose credential the provider refuses, or whose access it
     * suspends.
     */
    String REFUSED_CONNECTIONS = """
            SELECT c.id FROM connection c
            WHERE c.state = 'ACTIVE'
              AND (c.problems -> 'CREDENTIAL_REFUSED' IS NOT NULL OR c.problems -> 'PROVIDER_SUSPENDED' IS NOT NULL)""";

    /**
     * True for an event {@code e} that failed while the provider refused the credential or suspended the access, and
     * still waits for the provider to accept requests. It never holds a later event of its scope. The claim ends the
     * wait.
     */
    String WAITS_FOR_CREDENTIAL =
            "(e.credential_wait_started_at IS NOT NULL AND e.connection_id IS NOT NULL AND e.connection_id IN ("
                    + REFUSED_CONNECTIONS + "))";

    /** {@link #WAITS_FOR_CREDENTIAL} for an older event {@code o} of the scope. */
    String OLDER_WAITS_FOR_CREDENTIAL =
            "(o.credential_wait_started_at IS NOT NULL AND o.connection_id IS NOT NULL AND o.connection_id IN ("
                    + REFUSED_CONNECTIONS + "))";

    /** A claimed event as the claim returns it. */
    interface ClaimedRow {
        String getProvider();

        long getId();

        @Nullable
        Long getWorkspaceId();

        @Nullable
        Long getConnectionId();

        @Nullable
        String getHandlerKey();

        Instant getAvailableAt();

        String getSubject();

        @Nullable
        Long getServerId();

        @Nullable
        String getSourceServerUrl();

        @Nullable
        String getSender();

        String[] getAbout();

        @Nullable
        String getTraceContext();

        byte[] getPayload();

        Instant getReceivedAt();

        @Nullable
        Instant getTransientSince();

        int getAttempt();

        int getFailures();

        int getLeaseEpoch();
    }

    /** A failed event as the API shows it. */
    interface FailedEventRow {
        long getId();

        @Nullable
        Long getWorkspaceId();

        String getProvider();

        String getErrorClass();

        Instant getReceivedAt();

        Instant getFailedAt();

        @Nullable
        Instant getReplayedAt();

        @Nullable
        Long getReplayedBy();

        @Nullable
        Instant getEarliestRetryAt();

        @Nullable
        Instant getClosedAt();

        @Nullable
        String getCloseReason();

        @Nullable
        Long getClosedBy();
    }

    /** The events of one provider in one open or dead state. */
    interface BacklogRow {
        String getProvider();

        ProviderEventState getState();

        long getEvents();

        long getOldestDueSeconds();

        long getOldestLockWaitSeconds();

        long getNewestFailedEpochSeconds();
    }

    /**
     * An event that waits for the resume of its workspace counts as due and never as an event behind a lock. One that
     * waits for a credential or for the resume of its connection is not due: the connection shows why.
     */
    @WorkspaceAgnostic("The inbox backlog of the bound organization or the installation queue")
    @Query(
            value = """
            SELECT provider, state, count(*) AS events,
                   COALESCE(CAST(EXTRACT(EPOCH FROM clock_timestamp() - min(received_at)
                       FILTER (WHERE state = 'QUEUED' AND available_at <= clock_timestamp()
                                  AND NOT\s""" + WAITS_FOR_CREDENTIAL + """
                                  AND NOT (\s""" + CONNECTION_PAUSED + " AND NOT " + ONLY_REMOVES + """
                                  ) AND (lock_wait_started_at IS NULL OR\s"""
                    + WAITS_FOR_RESUME + """
                       ))) AS bigint), 0) AS "oldestDueSeconds",
                   COALESCE(CAST(EXTRACT(EPOCH FROM clock_timestamp() - min(lock_wait_started_at)
                       FILTER (WHERE state IN ('QUEUED', 'LEASED') AND\s""" + WAITS_FOR_RESUME + """
                        IS NOT TRUE)) AS bigint), 0)
                       AS "oldestLockWaitSeconds",
                   COALESCE(CAST(EXTRACT(EPOCH FROM max(ended_at) FILTER (WHERE state = 'DEAD')) AS bigint), 0)
                       AS "newestFailedEpochSeconds"
            FROM provider_event e LEFT JOIN workspace_standing w ON w.workspace_id = e.workspace_id
            WHERE state IN ('QUEUED', 'LEASED', 'DEAD') AND closed_at IS NULL
            GROUP BY provider, state
            """,
            nativeQuery = true)
    List<BacklogRow> backlog();

    String NEW_DELIVERY = """
            ON CONFLICT (organization_id, workspace_id, connection_id, provider, delivery_key) DO NOTHING
            """;

    /** One row as the receiver stores it. */
    @SuppressWarnings("ArrayRecordComponent") // The payload is the bytes as received; the record is only a parameter.
    record NewEvent(
            @Nullable Long workspaceId,
            String provider,
            String subject,
            @Nullable String handlerKey,
            String scopeKey,
            String deliveryKey,
            @Nullable Long serverId,
            @Nullable String sourceServerUrl,
            @Nullable Long connectionId,
            @Nullable String sender,
            String[] about,
            @Nullable String traceContext,
            byte[] payload) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "The receiver stores one row for each workspace that the delivery reaches, and installation rows")
    @Modifying
    @Query(value = """
            INSERT INTO provider_event
              (workspace_id, provider, subject, handler_key, scope_key, delivery_key, server_id, source_server_url, connection_id, sender, about, trace_context, payload, received_at, available_at,
               state, attempt, failures, lease_epoch)
            SELECT CAST(:#{#event.workspaceId()} AS bigint), :#{#event.provider()}, :#{#event.subject()},
                    :#{#event.handlerKey()}, :#{#event.scopeKey()}, :#{#event.deliveryKey()},
                    CAST(:#{#event.serverId()} AS bigint), :#{#event.sourceServerUrl()}, CAST(:#{#event.connectionId()} AS bigint), CAST(:#{#event.sender()} AS jsonb), CAST(:#{#event.about()} AS text[]),
                    CAST(:#{#event.traceContext()} AS jsonb),
                    :#{#event.payload()}, clock_timestamp(), clock_timestamp(), 'QUEUED', 0, 0, 0
            """ + NEW_DELIVERY, nativeQuery = true)
    int store(@Param("event") NewEvent event);

    interface ReceiptRow {
        long getId();

        Instant getReceivedAt();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            INSERT INTO provider_event
              (workspace_id, provider, subject, scope_key, delivery_key, server_id, source_server_url, connection_id, sender, about, trace_context, payload, received_at, available_at,
               state, attempt, failures, lease_epoch, ended_at)
            SELECT CAST(:#{#event.workspaceId()} AS bigint), :#{#event.provider()}, :#{#event.subject()},
                    :#{#event.scopeKey()}, :#{#event.deliveryKey()},
                    CAST(:#{#event.serverId()} AS bigint), :#{#event.sourceServerUrl()}, CAST(:#{#event.connectionId()} AS bigint), CAST(:#{#event.sender()} AS jsonb), CAST(:#{#event.about()} AS text[]),
                    CAST(:#{#event.traceContext()} AS jsonb),
                    :#{#event.payload()}, clock_timestamp(), clock_timestamp(), 'DONE', 0, 0, 0, clock_timestamp()
            """ + NEW_DELIVERY + """
            RETURNING id, received_at AS "receivedAt"
            """, nativeQuery = true)
    Optional<ReceiptRow> storeHandled(@Param("event") NewEvent event);

    /** Queues a row that was stored as handled, with the content that its handler reads. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE provider_event SET state = 'QUEUED', ended_at = NULL, handler_key = :handlerKey, payload = :payload
            WHERE id = :id AND workspace_id = :workspaceId AND state = 'DONE'
            """, nativeQuery = true)
    int enqueueHandled(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("handlerKey") @Nullable String handlerKey,
            @Param("payload") byte[] payload);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            DELETE FROM provider_event WHERE id = :id AND workspace_id = :workspaceId AND state = 'DONE'
            """, nativeQuery = true)
    int deleteHandled(@Param("workspaceId") long workspaceId, @Param("id") long id);

    /** Bounds implicit waits such as foreign keys and unique indexes for the caller's transaction. */
    @WorkspaceAgnostic("Sets a bound of the current transaction; it reads no table")
    @Query(value = "SELECT set_config('lock_timeout', :timeout, true)", nativeQuery = true)
    String boundLocks(@Param("timeout") String timeout);

    /** {@code SET LOCAL statement_timeout}: the bound ends with the caller's transaction. */
    @WorkspaceAgnostic("Sets a bound of the current transaction; it reads no table")
    @Query(value = "SELECT set_config('statement_timeout', :timeout, true)", nativeQuery = true)
    String boundStatements(@Param("timeout") String timeout);

    /**
     * Which event a server can take now. {@code fullProvider} holds every slot but the reserved one, or is empty.
     * {@code served} names the workspaces that had their turn in this round, each as {@code provider:workspaceId}.
     * {@code relax} lifts the rules of the round and of the share. The search starts after {@code afterId} unless it is 0.
     */
    @SuppressWarnings("ArrayRecordComponent") // PostgreSQL binds the arrays; the record is only a parameter.
    record ClaimSearch(
            long leaseSeconds,
            List<String> providers,
            String fullProvider,
            int allowance,
            boolean relax,
            String[] served,
            List<String> keys,
            Long[] skipped,
            Instant afterTime,
            long afterId) {}

    /**
     * The claim only filters by the state of the workspace, which it reads from the view of Workspaces without a lock.
     * What protects is the named step of the handler that holds the workspace ({@link ProviderEventStore#claimStep}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "One due event and its lease epoch for an active workspace, an event of a suspended workspace that only removes or the installation. Only supported routes or rows without a key qualify. The reservation checks only whether another provider is connected.")
    @Query(
            value = """
            WITH picked AS (
              SELECT e.id FROM provider_event e
              WHERE e.state = 'QUEUED' AND e.available_at <= (SELECT clock_timestamp())
                AND (:#{#search.relax()} OR ((e.provider || ':' || COALESCE(e.workspace_id, 0)) NOT IN (
                       SELECT unnest(CAST(:#{#search.served()} AS text[])))
                     AND (e.workspace_id IS NULL OR e.workspace_id NOT IN (
                       SELECT workspace_id FROM provider_event WHERE state = 'LEASED' AND workspace_id IS NOT NULL
                       GROUP BY workspace_id HAVING count(*) >= :#{#search.allowance()}))))
                AND e.provider IN (:#{#search.providers()})
                AND (e.handler_key IS NULL OR e.handler_key IN (:#{#search.keys()}))
                AND e.id <> ALL(CAST(:#{#search.skipped()} AS bigint[]))
                AND (:#{#search.afterId()} = 0 OR (e.available_at, e.id) > (:#{#search.afterTime()}, :#{#search.afterId()}))
                AND (e.provider <> :#{#search.fullProvider()} OR NOT EXISTS (
                     SELECT 1 FROM connection c JOIN workspace_standing w ON w.workspace_id = c.workspace_id
                     WHERE c.state = 'ACTIVE' AND c.paused_at IS NULL AND NOT w.paused
                       AND lower(c.kind) IN (:#{#search.providers()}) AND lower(c.kind) <> :#{#search.fullProvider()}))
                AND\s""" + MaintenanceBarrier.LIFTED + """
                AND (e.workspace_id IS NULL OR EXISTS (SELECT 1 FROM workspace_standing w
                                                       WHERE w.workspace_id = e.workspace_id
                                                         AND NOT\s""" + WAITS_FOR_RESUME + """
                ))
                AND NOT\s""" + WAITS_FOR_CREDENTIAL + """
                AND NOT EXISTS (SELECT 1 FROM provider_event o
                                WHERE o.scope_key = e.scope_key AND o.state IN ('QUEUED', 'LEASED')
                                  AND (o.state = 'LEASED' OR (o.id < e.id AND NOT\s"""
                    + OLDER_WAITS_FOR_CREDENTIAL + " AND NOT " + OLDER_CONNECTION_PAUSED + """
                )))
              ORDER BY e.available_at, e.id
              LIMIT 1 FOR UPDATE OF e SKIP LOCKED)
            UPDATE provider_event e SET state = 'LEASED', attempt = e.attempt + 1, lease_epoch = e.lease_epoch + 1,
                   credential_wait_started_at = NULL,
                   leased_until = clock_timestamp() + make_interval(secs => :#{#search.leaseSeconds()})
              FROM picked WHERE e.id = picked.id
            RETURNING e.id AS id, e.workspace_id AS "workspaceId", e.provider AS provider, e.handler_key AS "handlerKey", e.subject AS subject,
                      e.available_at AS "availableAt",
                      e.server_id AS "serverId", e.source_server_url AS "sourceServerUrl", e.connection_id AS "connectionId", CAST(e.sender AS text) AS sender, e.about AS about,
                      CAST(e.trace_context AS text) AS "traceContext", e.payload AS payload, e.received_at AS "receivedAt",
                      e.transient_since AS "transientSince", e.attempt AS attempt, e.failures AS failures, e.lease_epoch AS "leaseEpoch"
            """,
            nativeQuery = true)
    Optional<ClaimedRow> claim(@Param("search") ClaimSearch search);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Only the event locked by this claim, at its lease epoch and without a handler key")
    @Modifying
    @Query(value = """
            UPDATE provider_event SET handler_key = :handlerKey,
                   state = CASE WHEN :supported THEN 'LEASED' ELSE 'QUEUED' END,
                   leased_until = CASE WHEN :supported THEN leased_until ELSE NULL END,
                   attempt = CASE WHEN :supported THEN attempt ELSE attempt - 1 END
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch AND handler_key IS NULL
            """, nativeQuery = true)
    int resolveHandler(
            @Param("id") long id,
            @Param("epoch") int epoch,
            @Param("handlerKey") String handlerKey,
            @Param("supported") boolean supported);

    /** Nothing reads the payload of a handled event again. The row stays, so a repeated delivery finds it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            UPDATE provider_event e SET state = 'DONE', payload = ''::bytea, leased_until = NULL,
                   lock_wait_started_at = NULL, ended_at = clock_timestamp(), unanswered = :unanswered
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
              AND NOT EXISTS (SELECT 1 FROM workspace_standing w
                              WHERE w.workspace_id = e.workspace_id AND\s""" + WAITS_FOR_RESUME + """
              )
            """, nativeQuery = true)
    int complete(@Param("id") long id, @Param("epoch") int epoch, @Param("unanswered") @Nullable String unanswered);

    /** The subject of the event, if this call stored the reason. Retention can have deleted the event. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            UPDATE provider_event SET unanswered = :reason
            WHERE workspace_id = :workspaceId AND id = :id AND state = 'DONE' AND unanswered IS NULL
            RETURNING subject
            """, nativeQuery = true)
    Optional<String> recordUnanswered(
            @Param("workspaceId") long workspaceId, @Param("id") long id, @Param("reason") String reason);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            UPDATE provider_event e SET state = 'QUEUED', leased_until = NULL,
                   lock_wait_started_at = CASE WHEN :waitingForLock
                       THEN COALESCE(lock_wait_started_at, clock_timestamp()) END,
                   failures = failures + CASE WHEN :counted THEN 1 ELSE 0 END,
                   transient_since = CASE WHEN NOT :counted AND NOT EXISTS (SELECT 1 FROM workspace_standing w
                                                                            WHERE w.workspace_id = e.workspace_id AND\s""" + WAITS_FOR_RESUME + """
                       )
                       THEN COALESCE(transient_since, clock_timestamp()) END,
                   available_at = clock_timestamp() + make_interval(secs => :delaySeconds)
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
            """, nativeQuery = true)
    int retry(
            @Param("id") long id,
            @Param("epoch") int epoch,
            @Param("delaySeconds") double delaySeconds,
            @Param("counted") boolean counted,
            @Param("waitingForLock") boolean waitingForLock);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            UPDATE provider_event SET state = 'DEAD', leased_until = NULL, lock_wait_started_at = NULL, ended_at = clock_timestamp(),
                   error_class = :errorClass, available_at = clock_timestamp() + make_interval(secs => :waitSeconds)
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
            """, nativeQuery = true)
    int dead(
            @Param("id") long id,
            @Param("epoch") int epoch,
            @Param("errorClass") String errorClass,
            @Param("waitSeconds") double waitSeconds);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            WITH held AS (
              SELECT id FROM provider_event WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
              FOR NO KEY UPDATE SKIP LOCKED)
            UPDATE provider_event e SET leased_until = clock_timestamp() + make_interval(secs => :leaseSeconds)
            FROM held WHERE e.id = held.id
            """, nativeQuery = true)
    int renew(@Param("id") long id, @Param("epoch") int epoch, @Param("leaseSeconds") long leaseSeconds);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            UPDATE provider_event e SET state = 'QUEUED', leased_until = NULL, attempt = attempt - 1,
                   lock_wait_started_at = CASE WHEN NOT EXISTS (SELECT 1 FROM workspace_standing w
                                                                WHERE w.workspace_id = e.workspace_id AND\s""" + WAITS_FOR_RESUME + """
                       )
                       THEN lock_wait_started_at END
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
            """, nativeQuery = true)
    int release(@Param("id") long id, @Param("epoch") int epoch);

    /** Changes nothing when the provider accepts requests of the connection, or when the event only removes. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    @Modifying
    @Query(value = """
            UPDATE provider_event e SET state = 'QUEUED', leased_until = NULL, attempt = attempt - 1,
                   transient_since = NULL, lock_wait_started_at = NULL, credential_wait_started_at = clock_timestamp()
            WHERE id = :id AND state = 'LEASED' AND lease_epoch = :epoch
              AND e.connection_id IS NOT NULL AND e.connection_id IN (""" + REFUSED_CONNECTIONS + """
              ) AND NOT\s""" + ONLY_REMOVES, nativeQuery = true)
    int waitForCredential(@Param("id") long id, @Param("epoch") int epoch);

    interface ReapedRow {
        long getId();

        @Nullable
        Long getWorkspaceId();

        String getSubject();

        int getAttempt();

        ProviderEventState getState();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The reaper takes back the expired leases of every workspace")
    @Query(value = """
            WITH expired AS (
              SELECT id FROM provider_event WHERE state = 'LEASED' AND leased_until < clock_timestamp()
              FOR UPDATE SKIP LOCKED)
            UPDATE provider_event e SET leased_until = NULL, failures = failures + 1, transient_since = NULL, lock_wait_started_at = NULL,
                   state = CASE WHEN failures + 1 >= :maxAttempts THEN 'DEAD' ELSE 'QUEUED' END,
                   ended_at = CASE WHEN failures + 1 >= :maxAttempts THEN clock_timestamp() END,
                   error_class = CASE WHEN failures + 1 >= :maxAttempts THEN 'LeaseExpired' END,
                   available_at = clock_timestamp()
            FROM expired WHERE e.id = expired.id
            RETURNING e.id AS id, e.workspace_id AS "workspaceId", e.subject AS subject, e.attempt AS attempt,
                      e.state AS state
            """, nativeQuery = true)
    List<ReapedRow> reapExpired(@Param("maxAttempts") int maxAttempts);

    interface LeaseRow {
        ProviderEventState getState();

        int getLeaseEpoch();
    }

    String LEASE_READ = """
            SELECT state, lease_epoch AS "leaseEpoch" FROM provider_event WHERE id = :id
            """;
    String LEASE_LOCK = LEASE_READ + " FOR SHARE";

    interface LeaseAttemptRow extends LeaseRow {
        boolean getAcquired();
    }

    String LEASE_ATTEMPT_START = "WITH held AS MATERIALIZED (" + LEASE_READ;
    // A skipped row is busy, not erased. The fallback snapshot never permits a write.
    String LEASE_ATTEMPT_END = """
            )
            SELECT state, "leaseEpoch", true AS acquired FROM held
            UNION ALL
            SELECT state, lease_epoch AS "leaseEpoch", false AS acquired FROM provider_event
            WHERE id = :id AND NOT EXISTS (SELECT 1 FROM held)
            """;

    /** The workspace of an event, and whether its connection is paused now. */
    interface OriginRow {
        long getWorkspaceId();

        /** {@link #ONLY_REMOVES} */
        boolean getOnlyRemoves();

        /** {@link #CONNECTION_PAUSED} */
        boolean getConnectionPaused();
    }

    /** Empty for an event of the installation and for an erased event. */
    @WorkspaceAgnostic("The event id comes from the trusted claim, never from a request")
    @Query(
            value = "SELECT e.workspace_id AS \"workspaceId\", " + ONLY_REMOVES
                    + " AS \"onlyRemoves\", " + CONNECTION_PAUSED
                    + " AS \"connectionPaused\" FROM provider_event e WHERE e.id = :id AND e.workspace_id IS NOT NULL",
            nativeQuery = true)
    Optional<OriginRow> origin(@Param("id") long id);

    @WorkspaceAgnostic("The event id and epoch come from the trusted claim, never from a request")
    @Query(value = LEASE_ATTEMPT_START + " FOR KEY SHARE SKIP LOCKED" + LEASE_ATTEMPT_END, nativeQuery = true)
    Optional<LeaseAttemptRow> readLease(@Param("id") long id);

    interface ErasedRow extends LeaseRow {
        long getId();
    }

    /** SHARE permits independent nested writers, but blocks erasure and lease replacement until commit. */
    @WorkspaceAgnostic("The event id and epoch come from the trusted claim, never from a request")
    @Query(value = LEASE_ATTEMPT_START + " FOR SHARE SKIP LOCKED" + LEASE_ATTEMPT_END, nativeQuery = true)
    Optional<LeaseAttemptRow> lockLease(@Param("id") long id);

    /** Outcome recording holds no domain locks and can wait for a concurrent erasure to commit. */
    @WorkspaceAgnostic("The event id and epoch come from the trusted claim, never from a request")
    @Query(value = LEASE_LOCK, nativeQuery = true)
    Optional<LeaseRow> awaitLease(@Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The event id identifies the claimed row")
    @Modifying
    @Query(value = """
            INSERT INTO provider_event_step (event_id, step_name, processed_at)
            VALUES (:eventId, :step, clock_timestamp())
            ON CONFLICT (event_id, step_name) DO NOTHING
            """, nativeQuery = true)
    int claimStep(@Param("eventId") long eventId, @Param("step") String step);

    @WorkspaceAgnostic("The event id identifies the claimed row")
    @Query(value = """
            SELECT EXISTS(SELECT 1 FROM provider_event_step WHERE event_id = :eventId AND step_name = :step)
            """, nativeQuery = true)
    boolean hasStep(@Param("eventId") long eventId, @Param("step") String step);

    /** Whether the event arrived, or was replayed, more than {@code seconds} ago. */
    @WorkspaceAgnostic("The event id identifies the claimed row")
    @Query(value = """
            SELECT EXISTS(SELECT 1 FROM provider_event WHERE id = :eventId
              AND GREATEST(received_at, COALESCE(replayed_at, received_at)) < clock_timestamp() - make_interval(secs => :seconds))
            """, nativeQuery = true)
    boolean isOlderThan(@Param("eventId") long eventId, @Param("seconds") long seconds);

    /** Whether an earlier open event of the same workspace and provider shares a resource with this event. */
    @WorkspaceAgnostic("The event id identifies the claimed row; only rows of its own workspace match")
    @Query(value = """
            SELECT EXISTS(SELECT 1 FROM provider_event e JOIN provider_event o
              ON o.workspace_id = e.workspace_id AND o.provider = e.provider
             AND o.connection_id IS NOT DISTINCT FROM e.connection_id
             AND o.about && e.about
            WHERE e.id = :eventId AND o.id < e.id AND o.state IN ('QUEUED', 'LEASED'))
            """, nativeQuery = true)
    boolean hasEarlierOpen(@Param("eventId") long eventId);

    @WorkspaceAgnostic("The event id identifies the claimed row; only rows of its own workspace match")
    @Query(value = """
            SELECT o.payload FROM provider_event e JOIN provider_event o
              ON o.workspace_id = e.workspace_id AND o.provider = e.provider
             AND o.connection_id IS NOT DISTINCT FROM e.connection_id
             AND o.about && e.about
            WHERE e.id = :eventId AND o.id > e.id AND o.state IN ('QUEUED', 'LEASED')
            ORDER BY o.id
            """, nativeQuery = true)
    List<byte[]> laterOpenPayloads(@Param("eventId") long eventId);

    // Retention visits different sets in separate statements. Leave locked rows for the next pass.
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Retention removes the ended events of every workspace")
    @Modifying
    @Query(value = """
            DELETE FROM provider_event WHERE id IN (
              SELECT id FROM provider_event
              WHERE (state = 'DONE' AND ended_at < :doneBefore) OR (state = 'DEAD' AND ended_at < :deadBefore)
              FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int deleteEnded(@Param("doneBefore") Instant doneBefore, @Param("deadBefore") Instant deadBefore);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Retention removes the waiting events of every workspace")
    @Modifying
    @Query(value = """
            DELETE FROM provider_event WHERE id IN (
              SELECT e.id FROM provider_event e
              WHERE state = 'QUEUED' AND GREATEST(received_at, COALESCE(replayed_at, received_at)) < :before
                AND\s""" + WAITS_FOR_CREDENTIAL + " FOR UPDATE SKIP LOCKED)", nativeQuery = true)
    int deleteWaitingForCredential(@Param("before") Instant before);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Retention removes the waiting events of every workspace")
    @Modifying
    @Query(value = """
            DELETE FROM provider_event WHERE id IN (
              SELECT e.id FROM provider_event e JOIN workspace_standing w ON w.workspace_id = e.workspace_id
              WHERE e.state = 'QUEUED' AND GREATEST(e.received_at, COALESCE(e.replayed_at, e.received_at)) < :before
                AND\s""" + WAITS_FOR_RESUME + " FOR UPDATE OF e SKIP LOCKED)", nativeQuery = true)
    int deleteWaitingForResume(@Param("before") Instant before);

    String UNHANDLED = """
            WITH unhandled AS MATERIALIZED (
              SELECT id FROM provider_event
              WHERE workspace_id = :workspaceId AND provider = :provider AND state <> 'DONE'
            """;
    String END_UNHANDLED = """
            UPDATE provider_event e SET state = 'DONE', payload = ''::bytea, leased_until = NULL, lock_wait_started_at = NULL,
                   credential_wait_started_at = NULL, error_class = NULL, ended_at = clock_timestamp(),
                   closed_at = NULL, close_reason = NULL, closed_by = NULL
              FROM unhandled WHERE e.id = unhandled.id
            """;

    // A handler can claim a step before it locks the workspace or connection. The erasure holds both.
    // If the event is busy, roll back the source erasure and leave its date for the next pass.
    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    @Modifying
    @Query(
            value = UNHANDLED
                    + " AND (connection_id = :connectionId OR connection_id IS NULL) ORDER BY id FOR UPDATE NOWAIT) "
                    + END_UNHANDLED,
            nativeQuery = true)
    void endForDisconnect(
            @Param("workspaceId") long workspaceId,
            @Param("provider") String provider,
            @Param("connectionId") long connectionId);

    /**
     * Ends each other event that no server handled yet and that is about the resource. The row stays, so the provider
     * cannot deliver the event again. A handler that holds the event loses its lease before its next write.
     *
     * <p>A step shares the key of its event, and an update of the other columns does not wait for that. The lock does, so
     * the caller sees what an open step stored.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = UNHANDLED + """
                AND :resource = ANY(about) AND id <> :handledEvent
                AND (CAST(:connectionId AS bigint) IS NULL OR connection_id IS NULL OR connection_id = :connectionId)
              ORDER BY id FOR UPDATE)
            """ + END_UNHANDLED, nativeQuery = true)
    int endAbout(
            @Param("workspaceId") long workspaceId,
            @Param("provider") String provider,
            @Param("connectionId") @Nullable Long connectionId,
            @Param("resource") String resource,
            @Param("handledEvent") long handledEvent);

    interface ContentRow {
        long getId();

        byte[] getPayload();
    }

    /** The payload of an event does not change before the event ends, so this read needs no lock. */
    @Query(value = """
            SELECT id, payload FROM provider_event
            WHERE workspace_id = :workspaceId AND provider = :provider AND state <> 'DONE'
              AND EXISTS (SELECT 1 FROM unnest(CAST(:names AS text[])) name
                          WHERE strpos(convert_from(payload, 'UTF8'), name) > 0)
            ORDER BY id
            """, nativeQuery = true)
    List<ContentRow> unhandledNaming(
            @Param("workspaceId") long workspaceId, @Param("provider") String provider, @Param("names") String[] names);

    /** Ends those of the events that no server handled yet. It locks them as {@link #endAbout} does. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = UNHANDLED + " AND id IN (:ids) ORDER BY id FOR UPDATE) " + END_UNHANDLED, nativeQuery = true)
    int endUnhandled(
            @Param("workspaceId") long workspaceId,
            @Param("provider") String provider,
            @Param("ids") Collection<Long> ids);

    // A person erasure can reach rows of any workspace. Each bulk erasure locks events in id order.
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            DELETE FROM provider_event WHERE workspace_id = :workspaceId AND id IN (
              SELECT id FROM provider_event WHERE workspace_id = :workspaceId ORDER BY id FOR UPDATE)
            RETURNING id, state, lease_epoch AS "leaseEpoch"
            """, nativeQuery = true)
    List<ErasedRow> deleteWorkspace(@Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            DELETE FROM provider_event WHERE id IN (
              SELECT id FROM provider_event
              WHERE workspace_id = :workspaceId AND provider = :provider
                AND split_part(subject, '.', 3) = :resource
              ORDER BY id FOR UPDATE)
            RETURNING id, state, lease_epoch AS "leaseEpoch"
            """, nativeQuery = true)
    List<ErasedRow> deleteResource(
            @Param("workspaceId") long workspaceId,
            @Param("provider") String provider,
            @Param("resource") String resource);

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            DELETE FROM provider_event WHERE id IN (
              SELECT id FROM provider_event
              WHERE workspace_id = :workspaceId AND provider = :provider
                AND state <> 'DONE'
              ORDER BY id FOR UPDATE)
            RETURNING id, state, lease_epoch AS "leaseEpoch"
            """, nativeQuery = true)
    List<ErasedRow> deleteForDisconnect(@Param("workspaceId") long workspaceId, @Param("provider") String provider);

    String FAILED_EVENT = """
            e.id AS id, e.workspace_id AS "workspaceId", e.provider AS provider, e.error_class AS "errorClass",
            e.received_at AS "receivedAt", e.ended_at AS "failedAt", e.replayed_at AS "replayedAt",
            e.replayed_by AS "replayedBy", e.closed_at AS "closedAt", e.close_reason AS "closeReason", e.closed_by AS "closedBy",
            CASE WHEN e.available_at > clock_timestamp() THEN e.available_at END AS "earliestRetryAt"
            """;

    @WorkspaceAgnostic("The workspace is bound explicitly; null selects only installation rows")
    @Query(value = "SELECT " + FAILED_EVENT + """
            FROM provider_event e
            WHERE e.state = 'DEAD' AND e.workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
              AND e.id > :idAfter AND (e.closed_at IS NOT NULL) = :closed
            ORDER BY e.id LIMIT :limit
            """, nativeQuery = true)
    List<FailedEventRow> failedEvents(
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("closed") boolean closed,
            @Param("idAfter") long idAfter,
            @Param("limit") int limit);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The workspace is bound explicitly; null selects only installation rows")
    @Query(value = """
            WITH old AS (
              SELECT id, error_class, ended_at FROM provider_event
              WHERE id = :id AND state = 'DEAD' AND workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
              FOR UPDATE)
            UPDATE provider_event e SET state = 'QUEUED', attempt = 0, failures = 0, transient_since = NULL, lock_wait_started_at = NULL,
                   available_at = GREATEST(e.available_at, clock_timestamp()), ended_at = NULL, error_class = NULL, replayed_at = clock_timestamp(), replayed_by = :actor,
                   closed_at = NULL, close_reason = NULL, closed_by = NULL
              FROM old WHERE e.id = old.id
            RETURNING e.id AS id, e.workspace_id AS "workspaceId", e.provider AS provider,
                      old.error_class AS "errorClass", e.received_at AS "receivedAt", old.ended_at AS "failedAt",
                      e.replayed_at AS "replayedAt", e.replayed_by AS "replayedBy",
                      e.closed_at AS "closedAt", e.close_reason AS "closeReason", e.closed_by AS "closedBy",
                      CASE WHEN e.available_at > clock_timestamp() THEN e.available_at END AS "earliestRetryAt"
            """, nativeQuery = true)
    Optional<FailedEventRow> replay(
            @Param("workspaceId") @Nullable Long workspaceId, @Param("id") long id, @Param("actor") long actor);

    /** Closes a failed event, or opens it again without a reason. The payload stays, so a replay is still possible. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            UPDATE provider_event e SET close_reason = CAST(:reason AS varchar),
                   closed_at = CASE WHEN CAST(:reason AS varchar) IS NOT NULL THEN clock_timestamp() END,
                   closed_by = CAST(:actor AS bigint)
             WHERE e.id = :id AND e.state = 'DEAD' AND e.workspace_id = :workspaceId
            RETURNING\s""" + FAILED_EVENT, nativeQuery = true)
    Optional<FailedEventRow> close(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("reason") @Nullable String reason,
            @Param("actor") @Nullable Long actor);

    @Query(value = """
        SELECT CAST(id AS text) AS id, state, NULL AS "futureDueAt"
          FROM provider_event WHERE state IN ('QUEUED', 'LEASED')
           AND (workspace_id IN (:workspaceIds) OR workspace_id IS NULL)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(@Param("workspaceIds") List<Long> workspaceIds);
}
