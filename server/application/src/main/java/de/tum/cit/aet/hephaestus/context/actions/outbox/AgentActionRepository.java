package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The compare-and-set statements of the outbox. Every time is the database clock, so replicas with drifting clocks
 * agree on a lease. Every write after a claim names the claim's epoch and changes nothing when another claim took the
 * row. The trigger {@code guard_agent_action} refuses what {@link ActionState} does not allow.
 */
@Transactional(readOnly = true)
interface AgentActionRepository extends Repository<AgentAction, UUID> {

    String LIVE_ORIGINAL = """
        AND NOT EXISTS (SELECT FROM agent_action u WHERE u.workspace_id=a.workspace_id
          AND u.lane_key=a.lane_key AND u.kind='INTEGRATION'
          AND u.action_source->'source'->>'undo'='true' AND u.state NOT IN ('FAILED','CANCELLED'))
        """;

    @Query(value = """
        SELECT a.readback_ref FROM agent_action a
        WHERE a.workspace_id=:workspaceId AND a.kind='INTEGRATION' AND a.state='DONE'
          AND a.action_source->'source'->'owner'->>'connection'=cast(:connectionId as text)
          AND a.action_source->'source'->>'item'=:item AND a.action_source->'source'->>'undo'='false'
          AND a.action_source->'source'->>'authority'='session'
        """ + LIVE_ORIGINAL + " ORDER BY a.ended_at DESC,a.id DESC LIMIT 20", nativeQuery = true)
    @Transactional(readOnly = true)
    List<String> own(long workspaceId, long connectionId, String item);

    @Query(value = """
        SELECT a.readback_ref FROM agent_action a
        WHERE a.workspace_id=:workspaceId AND a.kind='INTEGRATION' AND a.state='DONE'
          AND a.action_source->'source'->'owner'->>'connection'=cast(:connectionId as text)
          AND a.action_source->'source'->>'item'=:item AND a.action_source->'source'->>'undo'='false'
          AND EXISTS (SELECT FROM jsonb_array_elements(CASE WHEN a.kind='INTEGRATION' THEN CAST(a.readback_ref AS jsonb)->'parts' END) p
                      WHERE p->'location'->>'object'=:message)
        """, nativeQuery = true)
    List<String> placements(long workspaceId, long connectionId, String item, String message);

    @Query(value = """
        SELECT a.readback_ref FROM agent_action a
        WHERE a.workspace_id=:workspaceId AND a.kind='INTEGRATION' AND a.state='DONE'
          AND a.action_source->'source'->>'item' IN (:items)
          AND a.action_source->'source'->>'undo'='false' AND a.readback_ref IS NOT NULL
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<String> receiptsOn(long workspaceId, Collection<String> items);

    @Query(value = """
        SELECT a.readback_ref FROM agent_action a WHERE a.workspace_id=:workspaceId AND a.kind='INTEGRATION'
          AND a.state='DONE' AND a.idempotency_key=:key AND a.action_source->'source'->>'undo'='false'
        """, nativeQuery = true)
    Optional<String> confirmed(long workspaceId, String key);

    @Query(value = """
        SELECT a.readback_ref FROM agent_action a WHERE a.workspace_id=:workspaceId AND a.kind='INTEGRATION'
          AND a.state='DONE' AND a.idempotency_key=:key AND a.action_source->'source'->>'undo'='false'
        """ + LIVE_ORIGINAL, nativeQuery = true)
    @Transactional(readOnly = true)
    Optional<String> liveOriginal(long workspaceId, String key);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM agent_action WHERE workspace_id=:workspaceId AND kind='INTEGRATION'
        AND action_source->'source'->'owner'->>'connection'=cast(:connectionId as text)
        """, nativeQuery = true)
    int eraseIntegration(long workspaceId, long connectionId);

    /**
     * Whether an attempt holds a change of an integration now and started its write. An action that waits for its next
     * readback ({@link #pause}) writes nothing.
     */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM agent_action WHERE workspace_id=:workspaceId AND kind='INTEGRATION'
          AND write_started_at IS NOT NULL AND state='EXECUTING' AND leased_until > clock_timestamp()
          AND next_attempt_at <= updated_at)
        """, nativeQuery = true)
    boolean integrationWriteRuns(long workspaceId);

    /** How many changes of the integrations started their write and have not ended. */
    @Query(value = """
        SELECT COUNT(*) FROM agent_action WHERE workspace_id=:workspaceId AND kind='INTEGRATION'
          AND write_started_at IS NOT NULL AND ended_at IS NULL
        """, nativeQuery = true)
    int countStartedIntegrationWrites(long workspaceId);

    String KNOWN_KIND = "kind IN (:kinds)";

    String UNRESOLVED_WORK_WRITE = """
            state = 'UNCERTAIN' AND write_started_at IS NOT NULL AND uncertainty_resolution IS NULL
            AND starts_with(lane_key, 'work-target:') AND kind = 'WORK_COMMENT' AND operation = 'POST'
            """;

    /**
     * A tool has the message, or confirmed its removal. Without this record nobody can show, correct or remove the
     * message. The record of a removal stays too: without it, a removed message looks as if it is still there.
     */
    String RECORD_OF_A_COMMENT = """
            kind = 'INTEGRATION' AND state = 'DONE' AND action_source->'source'->>'authority' = 'session'
            AND EXISTS (SELECT 1 FROM item i WHERE i.workspace_id = agent_action.workspace_id
              AND i.id = (agent_action.action_source->'source'->>'item')::bigint)
            """;

    String LANE_AVAILABLE = """
        NOT EXISTS (
          SELECT 1 FROM agent_action b
          WHERE b.lane_key = candidate.lane_key AND b.id <> candidate.id
            AND (b.state = 'EXECUTING'
              OR (candidate.state = 'ADMITTED' AND b.id < candidate.id AND (
                (b.state = 'ADMITTED' AND NOT EXISTS (
                  SELECT 1 FROM agent_action proof
                   WHERE proof.workspace_id = candidate.workspace_id AND proof.lane_key = candidate.lane_key
                     AND proof.id::text = candidate.payload->>'reconciles'
                     AND proof.state = 'UNCERTAIN' AND proof.write_started_at IS NOT NULL
                     AND proof.kind = 'WORK_COMMENT' AND proof.operation = 'POST'
                     AND proof.uncertainty_resolution IS NULL))
                OR (b.state = 'UNCERTAIN' AND b.write_started_at IS NOT NULL
                  AND b.uncertainty_resolution IS NULL AND starts_with(b.lane_key, 'work-target:')
                  AND b.kind = 'WORK_COMMENT' AND b.operation = 'POST'
                  AND b.id::text IS DISTINCT FROM candidate.payload->>'reconciles')))))
        AND NOT EXISTS (
          SELECT 1 FROM agent_action blocked
          WHERE candidate.operation = 'RETRACT' AND blocked.workspace_id = candidate.workspace_id
            AND blocked.id = CAST(candidate.payload->>'waitsForProofOf' AS uuid)
            AND blocked.operation = 'POST' AND blocked.state = 'UNCERTAIN' AND blocked.uncertainty_resolution IS NULL)
        """;

    String CLAIMED = """
            SELECT a.id AS "id", a.workspace_id AS "workspaceId", a.kind AS "kind", a.idempotency_key AS "idempotencyKey",
            a.delivery_key AS "deliveryKey",
            a.payload::text AS "payload", a.native_recipient::text AS "nativeRecipient", a.attempts AS "attempts", a.lease_epoch AS "epoch",
            a.write_started_at IS NOT NULL AS "writeStarted", a.seen AS "seen", a.readback_ref AS "readbackRef"
            """;

    /**
     * An action as its owner reads it ({@link LaneRow}). A reread waits with its next attempt after its last update. An
     * action that waits for its restore check reads as executing, so its owner leaves the lane to it.
     */
    String LANE = """
            SELECT id AS "id", kind AS "kind", idempotency_key AS "idempotencyKey",
              CASE WHEN restore_outcome = 'PENDING' THEN 'EXECUTING' ELSE state END AS "state",
              attempts AS "attempts",
              state = 'EXECUTING' AND next_attempt_at > updated_at AS "rereading", next_attempt_at AS "nextAttemptAt",
              stop_reason AS "stopReason", expires_at AS "expiresAt", created_at AS "createdAt",
              updated_at AS "updatedAt", wanted AS "wanted", seen = 'UNKNOWN' AS "unproven",
              (restore_outcome IS NOT DISTINCT FROM 'PENDING'
                OR (seen = 'UNKNOWN' AND write_started_at IS NULL)) AS "earlierWrite",
              CASE WHEN state = 'DONE' THEN readback_ref END AS "receipt"
            """;

    /**
     * What an uncertain action keeps, so that an admin can look at the provider once more. A message to one person keeps
     * nothing, because no admin may see it.
     */
    String UNPROVEN_PAYLOAD =
            "CASE WHEN kind = 'INTEGRATION' AND action_source->'source'->>'targetAccount' IS NULL THEN payload END";

    String ENDED = """
            SELECT id AS "id", workspace_id AS "workspaceId", kind AS "kind", idempotency_key AS "idempotencyKey",
              wanted AS "wanted", state AS "state", stop_reason AS "stopReason", readback_ref AS "readbackRef" FROM ended
            """;

    interface ClaimRow {
        UUID getId();

        @Nullable
        Long getWorkspaceId();

        String getKind();

        String getIdempotencyKey();

        String getDeliveryKey();

        String getPayload();

        @Nullable
        String getNativeRecipient();

        int getAttempts();

        long getEpoch();

        boolean getWriteStarted();

        String getSeen();

        @Nullable
        String getReadbackRef();
    }

    interface SettledRow {
        UUID getId();

        @Nullable
        Long getWorkspaceId();

        String getIdempotencyKey();

        @Nullable
        String getReadbackRef();

        String getKind();

        String getWanted();

        String getState();

        @Nullable
        String getStopReason();
    }

    String SCOPE_REQUIRES_CHECK = """
            (CASE WHEN CAST(:providerTarget AS text) IS NOT NULL THEN
               CAST(:restoreTime AS timestamptz) < b.held_since AND NOT EXISTS (
                 SELECT 1 FROM restore_target_read r
                  WHERE r.workspace_id = CAST(:workspaceId AS bigint)
                    AND r.provider_target = CAST(:providerTarget AS text)
                    AND r.barrier_held_since = b.held_since)
             WHEN CAST(:restoreTime AS timestamptz) IS NOT NULL THEN
               b.lifted_at IS NULL OR CAST(:restoreTime AS timestamptz) < b.held_since
             ELSE false END)
            """;

    /** A first removal is asked for something that may be there; a first write finds nothing of its own. */
    String SEEN_AT_FIRST = " CASE WHEN :wanted = 'GONE' THEN 'UNKNOWN' ELSE 'NOTHING' END ";

    String START_HELD = """
            EXISTS (SELECT 1 FROM restore_barrier b WHERE b.held_since IS NOT NULL AND (b.lifted_at IS NULL OR\s""" + SCOPE_REQUIRES_CHECK + "))";

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Inserts one action under its own workspace; the idempotency key is unique across the instance")
    @Query(value = """
            WITH inserted AS (
              INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload, action_source,
                subject_account_id, native_recipient, max_attempts, next_attempt_at, expires_at, created_at, updated_at,
                wanted, seen, restore_barrier_at, restore_outcome, check_after)
              SELECT :id, CAST(:workspaceId AS bigint), :kind, CAST(:operation AS varchar), :laneKey, :key, :deliveryKey, 'ADMITTED', CAST(:payload AS jsonb),
                CASE WHEN :kind='INTEGRATION' THEN CAST(:payload AS jsonb)-'target' END,
                CAST(:subject AS bigint), CAST(:nativeRecipient AS jsonb), :maxAttempts, clock_timestamp() + make_interval(secs => :delay),
                CAST(:expiresAt AS timestamptz), clock_timestamp(), clock_timestamp(), :wanted,""" + SEEN_AT_FIRST + """
                , b.held_since, CASE WHEN b.held_since IS NOT NULL THEN 'PENDING' END,
                CASE WHEN b.held_since IS NOT NULL THEN clock_timestamp() END
                FROM (SELECT 1) one
                LEFT JOIN restore_barrier b ON b.held_since IS NOT NULL AND\s""" + SCOPE_REQUIRES_CHECK + """
              ON CONFLICT (idempotency_key) DO NOTHING
              RETURNING id)
            SELECT id FROM inserted
            """, nativeQuery = true)
    Optional<UUID> insertAdmitted(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("kind") String kind,
            @Param("operation") @Nullable String operation,
            @Param("laneKey") String laneKey,
            @Param("key") String idempotencyKey,
            @Param("deliveryKey") String deliveryKey,
            @Param("payload") String payload,
            @Param("subject") @Nullable Long subjectAccountId,
            @Param("nativeRecipient") @Nullable String nativeRecipient,
            @Param("maxAttempts") int maxAttempts,
            @Param("expiresAt") @Nullable Instant expiresAt,
            @Param("delay") long delaySeconds,
            @Param("restoreTime") @Nullable Instant restoreTime,
            @Param("providerTarget") @Nullable String providerTarget,
            @Param("wanted") String wanted);

    /**
     * Starts a new revision of an action that ended in one of {@code ended}, as {@link #insertAdmitted} would write it,
     * also with its restore check. The row keeps its id, its lease epoch and what was seen, so a late result of an
     * earlier revision changes nothing, and the new one looks before it writes. A live
     * action stays as it is.
     */
    @Query(value = """
            WITH reopened AS (
              UPDATE agent_action a
                 SET state = 'ADMITTED', wanted = :#{#r.wanted()}, wanted_revision = a.wanted_revision + 1, lane_key = :#{#r.laneKey()},
                     delivery_key = :#{#r.deliveryKey()}, payload = CAST(:#{#r.payload()} AS jsonb),
                     action_source = CASE WHEN a.kind='INTEGRATION' THEN CAST(:#{#r.payload()} AS jsonb)-'target' END,
                     subject_account_id = CAST(:#{#r.subject()} AS bigint), native_recipient = CAST(:#{#r.nativeRecipient()} AS jsonb),
                     attempts = 0, max_attempts = :#{#r.maxAttempts()},
                     next_attempt_at = clock_timestamp() + make_interval(secs => :#{#r.delay()}),
                     expires_at = CAST(:#{#r.expiresAt()} AS timestamptz), created_at = clock_timestamp(),
                     updated_at = clock_timestamp(), ended_at = NULL, stop_reason = NULL, write_started_at = NULL,
                     readback_ref = NULL,
                     restore_barrier_at = b.held_since,
                     restore_outcome = CASE WHEN b.held_since IS NOT NULL THEN 'PENDING' END, restore_reason = NULL,
                     check_after = CASE WHEN b.held_since IS NOT NULL THEN clock_timestamp() END,
                     check_leased_until = NULL, check_token = NULL, checks = 0
                FROM (SELECT 1) one
                LEFT JOIN restore_barrier b ON b.held_since IS NOT NULL AND\s""" + SCOPE_REQUIRES_CHECK + """
               WHERE a.workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint) AND a.kind = :#{#r.kind()}
                 AND a.idempotency_key = :#{#r.key()} AND a.state IN (:ended)
              RETURNING a.id)
            SELECT id FROM reopened
            """, nativeQuery = true)
    Optional<UUID> reopen(
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("restoreTime") @Nullable Instant restoreTime,
            @Param("providerTarget") @Nullable String providerTarget,
            @Param("r") Revision revision,
            @Param("ended") Collection<String> ended);

    /** What a new revision of an action writes. {@code delay} is in seconds. */
    record Revision(
            String kind,
            String laneKey,
            String key,
            String deliveryKey,
            String payload,
            @Nullable Long subject,
            @Nullable String nativeRecipient,
            int maxAttempts,
            @Nullable Instant expiresAt,
            long delay,
            String wanted) {}

    /** The actions of some owners that wait for an attempt, in the order of their lanes. */
    @Query(value = """
            SELECT id FROM agent_action WHERE workspace_id = :workspaceId AND state = 'ADMITTED'
               AND EXISTS (SELECT 1 FROM unnest(CAST(:prefixes AS text[])) AS owned(prefix)
                            WHERE starts_with(idempotency_key, owned.prefix))
             ORDER BY created_at, id
            """, nativeQuery = true)
    List<UUID> waitingWithKeyPrefixes(long workspaceId, String[] prefixes);

    /** Ends the wait of an action for its next attempt. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE agent_action SET next_attempt_at = clock_timestamp()
             WHERE workspace_id = :workspaceId AND id = :id AND state = 'ADMITTED'
               AND next_attempt_at > clock_timestamp()
            """, nativeQuery = true)
    int endWait(long workspaceId, UUID id);

    /**
     * Takes one admitted action under a new lease when it is due and heads its lane: the caller that
     * owns the effect carries it out at once ({@link ActionExecutor#runNow(UUID)}).
     */
    @WorkspaceAgnostic("Claims one action by its id")
    @Query(
            value = """
            WITH a AS (
              UPDATE agent_action candidate
                 SET state = 'EXECUTING', lease_epoch = candidate.lease_epoch + 1, attempts = candidate.attempts + 1,
                     leased_until = clock_timestamp() + make_interval(secs => :lease), updated_at = clock_timestamp()
               WHERE candidate.id = :id AND candidate.state = 'ADMITTED' AND\s""" + KNOWN_KIND + """
                 AND\s""" + MaintenanceBarrier.LIFTED + """
                 AND\s""" + RestoreBarrier.DOWN + """
                 AND candidate.restore_outcome IS DISTINCT FROM 'PENDING'
                 AND candidate.next_attempt_at <= clock_timestamp()
                 AND (candidate.expires_at IS NULL OR candidate.expires_at > clock_timestamp())
                 AND\s"""
                    + LANE_AVAILABLE
                    + """
              RETURNING candidate.*)
            """ + CLAIMED
                    + " FROM a",
            nativeQuery = true)
    Optional<ClaimRow> claimById(
            @Param("id") UUID id, @Param("lease") long leaseSeconds, @Param("kinds") Collection<String> kinds);

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @WorkspaceAgnostic("Reads a database-wide advisory lock and no table")
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    @WorkspaceAgnostic("The idempotency key is unique across the instance and names one action")
    @Query(
            value = "SELECT id FROM agent_action WHERE idempotency_key = :key"
                    + " AND NOT (wanted = 'NOT_SENT' AND ended_at IS NULL)",
            nativeQuery = true)
    Optional<UUID> findKeptByIdempotencyKey(@Param("key") String idempotencyKey);

    /** Whether this attempt still holds its action: the epoch is current and the lease runs. */
    @WorkspaceAgnostic("Checks one claimed action by its id and epoch")
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_action
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING' AND leased_until > clock_timestamp())
            """, nativeQuery = true)
    boolean holds(@Param("id") UUID id, @Param("epoch") long epoch);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_action
             WHERE id = :id AND workspace_id = :workspaceId AND lease_epoch = :epoch
               AND write_started_at IS NOT NULL)
            """, nativeQuery = true)
    boolean writeStarted(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("epoch") long epoch);

    interface LaneRow {
        UUID getId();

        String getKind();

        String getIdempotencyKey();

        String getState();

        int getAttempts();

        boolean getRereading();

        Instant getNextAttemptAt();

        @Nullable
        String getStopReason();

        @Nullable
        Instant getExpiresAt();

        Instant getCreatedAt();

        Instant getUpdatedAt();

        String getWanted();

        boolean getUnproven();

        boolean getEarlierWrite();

        @Nullable
        String getReceipt();
    }

    /**
     * The newest action of one owner. An action that waits for its next readback has its next attempt after its last
     * update ({@link #pause}); a running claim does not.
     */
    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestWithKeyPrefix(long workspaceId, String prefix);

    @Query(value = LANE + """
              FROM agent_action
             WHERE subject_account_id = :account AND workspace_id = :workspaceId AND kind = :kind
               AND right(idempotency_key, length(:suffix)) = :suffix
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestOfAccount(long workspaceId, long account, String kind, String suffix);

    /** Reads no table. */
    @Query(
            value =
                    "SELECT true FROM pg_advisory_xact_lock(hashtextextended('agent-action:' || CAST(:workspaceId AS text) || ':' || :name, 0))",
            nativeQuery = true)
    boolean lockName(long workspaceId, String name);

    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
                AND right(idempotency_key, length(:suffix)) <> :suffix
                AND (CAST(:before AS timestamptz) IS NULL OR created_at < CAST(:before AS timestamptz))
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestWithKeyPrefixExcept(
            long workspaceId, String prefix, String suffix, @Nullable Instant before);

    /**
     * The newest action under each prefix that has one. Each prefix is a range of {@code idx_agent_action_key_prefix},
     * which sorts by code point, so the read does not grow with the workspace's outbox. The upper bound is the prefix
     * followed by the last code point.
     */
    @Query(value = LANE + """
              FROM (SELECT latest.* FROM unnest(CAST(:prefixes AS text[])) AS owned(prefix)
                     CROSS JOIN LATERAL (
                       SELECT * FROM agent_action
                        WHERE workspace_id = :workspaceId AND idempotency_key COLLATE "C" >= owned.prefix
                          AND idempotency_key COLLATE "C" < owned.prefix || chr(1114111)
                        ORDER BY created_at DESC, id DESC LIMIT 1) latest) newest
            """, nativeQuery = true)
    List<LaneRow> newestWithKeyPrefixes(long workspaceId, String[] prefixes);

    @Query(value = """
            SELECT id FROM agent_action WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
            AND\s""" + UNRESOLVED_WORK_WRITE + """
            ORDER BY id LIMIT 1
            """, nativeQuery = true)
    Optional<UUID> unresolvedWithKeyPrefix(long workspaceId, String prefix);

    @Query(
            value = "SELECT delivery_key FROM agent_action WHERE workspace_id = :workspaceId AND id = :id",
            nativeQuery = true)
    Optional<String> deliveryKey(long workspaceId, UUID id);

    @Query(
            value = "SELECT payload::text FROM agent_action WHERE workspace_id = :workspaceId AND id = :id",
            nativeQuery = true)
    Optional<String> payload(long workspaceId, UUID id);

    @Query(value = """
        SELECT CAST(action_source->'source' AS text) FROM agent_action
        WHERE workspace_id=:workspaceId AND id=:id AND kind='INTEGRATION'
        AND action_source->>'acknowledgement'='false'
        """, nativeQuery = true)
    Optional<String> integrationDecision(long workspaceId, UUID id);

    interface BlockedWorkLanes {
        long getLanes();

        long getOldestBlockedSeconds();
    }

    @WorkspaceAgnostic("Counts blocked work-copy lanes across the instance without names or content")
    @Query(value = """
        WITH uncertain AS (SELECT id, workspace_id, lane_key, ended_at FROM agent_action
            WHERE \
        """ + UNRESOLVED_WORK_WRITE + """
        )
        SELECT COUNT(DISTINCT u.lane_key) AS lanes,
          COALESCE(FLOOR(EXTRACT(EPOCH FROM clock_timestamp() - MIN(u.ended_at))), 0)::bigint AS "oldestBlockedSeconds"
        FROM uncertain u WHERE EXISTS (
            SELECT 1 FROM agent_action waiting
            WHERE waiting.workspace_id = u.workspace_id AND waiting.lane_key = u.lane_key
              AND waiting.id > u.id AND waiting.state = 'ADMITTED' AND waiting.next_attempt_at <= clock_timestamp()
              AND (waiting.expires_at IS NULL OR waiting.expires_at > clock_timestamp())
              AND waiting.restore_outcome IS DISTINCT FROM 'PENDING'
              AND waiting.kind = 'WORK_COMMENT' AND waiting.operation = 'POST'
              AND jsonb_exists(waiting.payload, 'copyLane'))
        """, nativeQuery = true)
    Optional<BlockedWorkLanes> blockedWorkLanes();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE agent_action SET uncertainty_resolution = :resolution
            WHERE workspace_id = :workspaceId AND id = :id AND\s""" + UNRESOLVED_WORK_WRITE, nativeQuery = true)
    int resolveUncertainty(long workspaceId, UUID id, String resolution);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE agent_action SET uncertainty_resolution = 'ERASED'
            WHERE workspace_id = :workspaceId
              AND EXISTS (SELECT 1 FROM unnest(CAST(:prefixes AS text[])) AS owned(prefix)
                           WHERE starts_with(idempotency_key, owned.prefix))
              AND\s""" + UNRESOLVED_WORK_WRITE, nativeQuery = true)
    int resolveErased(long workspaceId, String[] prefixes);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A claim moves every action of the unclaimed account, whatever its workspace")
    @Modifying
    @Query(value = """
            WITH locked AS MATERIALIZED (
              SELECT id FROM agent_action WHERE subject_account_id = :unclaimed ORDER BY id FOR UPDATE)
            UPDATE agent_action AS moved SET subject_account_id = :claimed
            FROM locked WHERE moved.id = locked.id""", nativeQuery = true)
    int absorbAccount(long claimed, long unclaimed);

    @Query(value = """
            SELECT subject_account_id FROM agent_action
            WHERE workspace_id = :workspaceId AND id = :id AND subject_account_id IS NOT NULL
            """, nativeQuery = true)
    Optional<Long> subjectAccount(long workspaceId, UUID id);

    @Query(value = """
            SELECT subject_account_id FROM agent_action
            WHERE workspace_id = :workspaceId AND lane_key = :lane AND subject_account_id IS NOT NULL
            ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<Long> newestSubjectInLane(@Param("workspaceId") long workspaceId, @Param("lane") String laneKey);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_action
            WHERE workspace_id = :workspaceId AND lane_key = :lane AND state = 'DONE'
              AND position(:part IN idempotency_key) > 0)
            """, nativeQuery = true)
    boolean existsDoneInLane(
            @Param("workspaceId") long workspaceId, @Param("lane") String laneKey, @Param("part") String keyPart);

    /** The lease epoch of one action of a workspace: each claim raises it. */
    @Query(
            value = "SELECT lease_epoch FROM agent_action WHERE workspace_id = :workspaceId AND id = :id",
            nativeQuery = true)
    Optional<Long> leaseEpoch(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @Query(value = """
            SELECT * FROM agent_action
            WHERE workspace_id = :workspaceId AND id = :id AND subject_account_id = :accountId
              AND kind = 'WORK_COMMENT' AND operation = 'POST'
            FOR UPDATE
            """, nativeQuery = true)
    Optional<AgentAction> lockCopyForRestore(long workspaceId, UUID id, long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE agent_action
            SET state = 'CANCELLED', stop_reason = 'SUPERSEDED', payload = NULL, leased_until = NULL,
                check_leased_until = NULL, check_token = NULL, check_after = NULL,
                restore_outcome = CASE WHEN restore_outcome = 'PENDING' THEN 'LOCATED' ELSE restore_outcome END,
                ended_at = clock_timestamp(), updated_at = clock_timestamp()
            WHERE workspace_id = :workspaceId AND id = :id AND ended_at IS NULL AND write_started_at IS NULL
              AND kind = 'WORK_COMMENT' AND operation = 'POST'
            """, nativeQuery = true)
    int replaceUnstartedCopy(long workspaceId, UUID id);

    /** The actions of a workspace under these keys. */
    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND idempotency_key IN (:keys)
            """, nativeQuery = true)
    List<LaneRow> findByKeys(@Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    /** A live action that its owner withdraws, before the withdrawal. */
    interface WithdrawnRow {
        UUID getId();

        boolean getExecuting();
    }

    String LOCK_LIVE = """
            SELECT id AS "id", state = 'EXECUTING' AS "executing"
              FROM agent_action WHERE workspace_id = :workspaceId AND ended_at IS NULL AND
            """;

    /**
     * Whether one of the actions may have written, also one that ended. A mark and an earlier revision that may have
     * written each say so. So does a restore: its check can have found a part of the effect, and it does not look for an
     * effect that it repeats. It locks nothing, because retention deletes ended actions in another order.
     */
    String MAY_HAVE_WRITTEN = """
            SELECT count(*) > 0 AS "mayHaveWritten"
              FROM agent_action WHERE workspace_id = :workspaceId
               AND (write_started_at IS NOT NULL OR seen <> 'NOTHING' OR restore_outcome IS NOT NULL) AND
            """;

    /** Locks the live actions of the lane. */
    @Query(value = LOCK_LIVE + " lane_key = :lane ORDER BY id FOR UPDATE", nativeQuery = true)
    List<WithdrawnRow> lockLaneToWithdraw(@Param("workspaceId") long workspaceId, @Param("lane") String laneKey);

    /** Read it under the locks of {@link #lockLaneToWithdraw}: an attempt that ended before them is seen here. */
    @Query(value = MAY_HAVE_WRITTEN + " lane_key = :lane", nativeQuery = true)
    boolean laneMayHaveWritten(@Param("workspaceId") long workspaceId, @Param("lane") String laneKey);

    /** {@link #lockLaneToWithdraw} for the actions of one owner, when multiple owners share a lane. */
    @Query(value = LOCK_LIVE + " starts_with(idempotency_key, :prefix) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<WithdrawnRow> lockKeyPrefixToWithdraw(@Param("workspaceId") long workspaceId, @Param("prefix") String prefix);

    /** {@link #laneMayHaveWritten} for the actions of one owner. */
    @Query(value = MAY_HAVE_WRITTEN + " starts_with(idempotency_key, :prefix)", nativeQuery = true)
    boolean keyPrefixMayHaveWritten(@Param("workspaceId") long workspaceId, @Param("prefix") String prefix);

    /**
     * Ends the actions that wait. One that runs without a mark is told not to start its write. One with a mark, or with
     * an open restore check, stays as it is.
     */
    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
              UPDATE agent_action
                 SET wanted = CASE WHEN state = 'EXECUTING' THEN 'NOT_SENT' ELSE wanted END,
                     state = CASE WHEN state = 'EXECUTING' THEN state ELSE 'CANCELLED' END,
                     stop_reason = CASE WHEN state = 'EXECUTING' THEN stop_reason ELSE 'WITHDRAWN' END,
                     payload = CASE WHEN state = 'EXECUTING' THEN payload END,
                     ended_at = CASE WHEN state = 'EXECUTING' THEN ended_at ELSE clock_timestamp() END,
                     updated_at = clock_timestamp()
               WHERE workspace_id = :workspaceId AND id IN (:ids) AND ended_at IS NULL AND write_started_at IS NULL
                 AND restore_outcome IS DISTINCT FROM 'PENDING'
            """, nativeQuery = true)
    void withdraw(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The most attempts of a live action of these kinds; 0 when none is live. */
    @WorkspaceAgnostic("One instance-wide maximum; it reads no content or identifiers")
    @Query(value = """
            SELECT COALESCE(MAX(attempts), 0) FROM agent_action
             WHERE kind IN (:kinds) AND state IN ('ADMITTED', 'EXECUTING')
            """, nativeQuery = true)
    int maxLiveAttempts(@Param("kinds") Collection<String> kinds);

    /** What the newest attempt of a kind left behind, and how many actions of the kind wait after a failed one. */
    interface LastAttemptRow {
        String getState();

        Instant getAt();

        long getWaitingForRetry();
    }

    /**
     * The newest attempt of a kind, ended or waiting for its next one. An action that expired or was withheld counts only
     * when it had an earlier attempt. One that a restore holds or ended does not count.
     * The two branches use the indexes on the end time and on the admitted rows.
     */
    @WorkspaceAgnostic("One instance-wide reading of a kind; it reads no content or identifiers")
    @Query(value = """
            SELECT newest.state AS "state", newest.at AS "at",
                   (SELECT count(*) FROM agent_action
                     WHERE kind = :kind AND state = 'ADMITTED' AND attempts > 0
                       AND restore_outcome IS DISTINCT FROM 'PENDING') AS "waitingForRetry"
              FROM ((SELECT state, ended_at AS at FROM agent_action
                      WHERE kind = :kind AND ended_at IS NOT NULL AND attempts > 0
                        AND (stop_reason IN ('COMPLETED', 'WRITE_UNCONFIRMED', 'LEASE_LOST_AFTER_WRITE', 'REJECTED',
                                             'ATTEMPTS_EXHAUSTED')
                          OR (stop_reason IN ('EXPIRED', 'SILENCED', 'WITHDRAWN', 'RECIPIENT_UNAVAILABLE', 'NOT_CONFIGURED')
                              AND attempts > 1))
                      ORDER BY ended_at DESC LIMIT 1)
                    UNION ALL
                    (SELECT state, updated_at AS at FROM agent_action
                      WHERE kind = :kind AND state = 'ADMITTED' AND attempts > 0
                        AND restore_outcome IS DISTINCT FROM 'PENDING'
                      ORDER BY updated_at DESC LIMIT 1)) newest
             ORDER BY newest.at DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LastAttemptRow> lastAttempt(@Param("kind") String kind);

    @Query(value = "SELECT " + START_HELD, nativeQuery = true)
    boolean sendingHeld(
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("restoreTime") @Nullable Instant restoreTime,
            @Param("providerTarget") @Nullable String providerTarget);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Inserts one action under its own workspace, already claimed by its caller")
    @Query(
            value = """
            WITH a AS (
              INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload,
                subject_account_id, native_recipient, attempts, max_attempts, next_attempt_at, expires_at, lease_epoch, leased_until,
                created_at, updated_at, wanted, seen)
              SELECT :id, CAST(:workspaceId AS bigint), :kind, CAST(:operation AS varchar), :laneKey, :key, :deliveryKey, 'EXECUTING', CAST(:payload AS jsonb),
                CAST(:subject AS bigint), CAST(:nativeRecipient AS jsonb), 1, :maxAttempts, clock_timestamp(), CAST(:expiresAt AS timestamptz), 1,
                clock_timestamp() + make_interval(secs => :lease), clock_timestamp(), clock_timestamp(), :wanted,""" + SEEN_AT_FIRST + """
               WHERE\s""" + MaintenanceBarrier.LIFTED + " AND NOT " + START_HELD + """
              ON CONFLICT (idempotency_key) DO NOTHING
              RETURNING *)
            """ + CLAIMED
                    + " FROM a",
            nativeQuery = true)
    Optional<ClaimRow> insertExecuting(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("kind") String kind,
            @Param("operation") @Nullable String operation,
            @Param("laneKey") String laneKey,
            @Param("key") String idempotencyKey,
            @Param("deliveryKey") String deliveryKey,
            @Param("payload") String payload,
            @Param("subject") @Nullable Long subjectAccountId,
            @Param("nativeRecipient") @Nullable String nativeRecipient,
            @Param("maxAttempts") int maxAttempts,
            @Param("expiresAt") @Nullable Instant expiresAt,
            @Param("lease") long leaseSeconds,
            @Param("restoreTime") @Nullable Instant restoreTime,
            @Param("providerTarget") @Nullable String providerTarget,
            @Param("wanted") String wanted);

    /** The actions that have not ended, of one kind in one state, and how long the oldest due one has waited. */
    interface BacklogRow {
        String getKind();

        String getState();

        long getActions();

        /**
         * Seconds since the oldest due action of the kind became due; 0 when none is. An admitted action is due from its
         * {@code next_attempt_at}; an executing one whose lease expired, which no replica took again, from its {@code
         * leased_until}.
         */
        long getOldestDueSeconds();

        /**
         * Seconds since the oldest of these actions was admitted. A deferred action becomes due again later each time,
         * so only this age shows that it never ends.
         */
        long getOldestOpenSeconds();
    }

    /** One pass over the actions that have not ended, for the backlog gauges; ended rows are not read. */
    @WorkspaceAgnostic("The outbox backlog of the whole instance; it names no workspace")
    @Query(value = """
            SELECT kind AS "kind", state AS "state", count(*) AS "actions",
                   COALESCE(floor(max(EXTRACT(EPOCH FROM clock_timestamp()
                                      - CASE state WHEN 'ADMITTED' THEN next_attempt_at ELSE leased_until END))
                       FILTER (WHERE (state = 'ADMITTED' AND next_attempt_at <= clock_timestamp())
                                  OR (state = 'EXECUTING' AND leased_until <= clock_timestamp()))), 0)::bigint
                       AS "oldestDueSeconds",
                   COALESCE(floor(max(EXTRACT(EPOCH FROM clock_timestamp() - created_at))), 0)::bigint
                       AS "oldestOpenSeconds"
              FROM agent_action WHERE state IN ('ADMITTED', 'EXECUTING') AND\s""" + KNOWN_KIND + """
             GROUP BY kind, state
            """, nativeQuery = true)
    List<BacklogRow> backlog(@Param("kinds") Collection<String> kinds);

    /** A check starts waiting at the later of the barrier's raise and the action's admission. */
    @WorkspaceAgnostic("Samples the pending restore checks of the whole instance")
    @Query(value = """
        SELECT COALESCE(CAST(EXTRACT(EPOCH FROM
                   clock_timestamp() - MIN(GREATEST(restore_barrier_at, created_at))) AS bigint), 0)
          FROM agent_action WHERE restore_outcome = 'PENDING'
        """, nativeQuery = true)
    long oldestPendingCheckSeconds();

    /**
     * Takes up to {@code limit} due lane heads: an admitted action whose time has come, or one whose lease expired.
     * A lane runs one action at a time: an action waits while another of its lane executes, and an admitted one also
     * waits for an earlier one that has not started. A reclaim never waits, or a lane whose holder crashed would stall.
     * The unique index {@code ux_agent_action_lane_executing} refuses a second claim that another replica made at
     * the same moment. An at-most-once kind whose write may have started is never taken again. An expired action is not
     * taken, nor an expired one that lost its lease before any write, nor one that its owner withdrew.
     * {@link ActionStore#endStale} ends them. A lost lease whose write may have started is taken again to read back,
     * expired or not. A removal is not: it would delete after its last time. The claim ends the wait of the action, also
     * when a restore check answered before that wait was over, so that a running attempt never reads as a reread.
     */
    @WorkspaceAgnostic("One executor claims the due lane heads of every workspace and of the instance")
    @Query(
            value = """
            WITH due AS (
              SELECT candidate.id FROM agent_action candidate
               WHERE\s""" + KNOWN_KIND + """
                 AND\s""" + MaintenanceBarrier.LIFTED + """
                 AND\s""" + RestoreBarrier.DOWN + """
                 AND candidate.restore_outcome IS DISTINCT FROM 'PENDING'
                 AND ((candidate.state = 'ADMITTED' AND candidate.next_attempt_at <= clock_timestamp()
                       AND (candidate.expires_at IS NULL OR candidate.expires_at > clock_timestamp()))
                   OR (candidate.state = 'EXECUTING' AND candidate.leased_until <= clock_timestamp()
                       AND candidate.attempts < candidate.max_attempts AND candidate.wanted <> 'NOT_SENT'
                       AND (candidate.write_started_at IS NULL OR candidate.kind NOT IN (:atMostOnce))
                       AND ((candidate.write_started_at IS NOT NULL AND candidate.wanted = 'PRESENT')
                         OR candidate.expires_at IS NULL OR candidate.expires_at > clock_timestamp())))
                 AND\s"""
                    + LANE_AVAILABLE
                    + """
               ORDER BY candidate.next_attempt_at, candidate.id
               LIMIT :limit
               FOR UPDATE OF candidate SKIP LOCKED),
            a AS (
              UPDATE agent_action c
                 SET state = 'EXECUTING', lease_epoch = c.lease_epoch + 1, attempts = c.attempts + 1,
                     leased_until = clock_timestamp() + make_interval(secs => :lease), updated_at = clock_timestamp(),
                     next_attempt_at = LEAST(c.next_attempt_at, now())
                FROM due WHERE c.id = due.id
              RETURNING c.*)
            """ + CLAIMED
                    + " FROM a",
            nativeQuery = true)
    List<ClaimRow> claim(
            @Param("limit") int limit,
            @Param("lease") long leaseSeconds,
            @Param("atMostOnce") Collection<String> atMostOnceKinds,
            @Param("kinds") Collection<String> kinds);

    /**
     * Locks the claim in its workspace after its source answered. Instance actions have a null workspace. An action
     * past its expiry that has not started is refused: its first write starts before {@code expires_at} or never. A
     * removal is refused past its expiry in every case.
     *
     * @return what the action wants, because its owner can have withdrawn it
     */
    @Query(value = """
            SELECT wanted FROM agent_action
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
               AND workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
               AND leased_until > clock_timestamp() + make_interval(secs => :margin)
               AND ((write_started_at IS NOT NULL AND wanted = 'PRESENT') OR expires_at IS NULL OR expires_at > clock_timestamp())
             FOR UPDATE
            """, nativeQuery = true)
    Optional<String> lockForWrite(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("epoch") long epoch,
            @Param("margin") long marginSeconds);

    /**
     * Records that the provider call starts now. Refused when another claim took the action, when an erasure deleted
     * it, when less than {@code margin} of the lease is left: a reclaim must never overlap a call, or when the first
     * write would start after the action's expiry. The first write clears the expiry: a started action settles however
     * long that takes, also after a refusal of the provider clears its write fence. A removal keeps its expiry, because
     * somebody waits for its end.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Fences one claimed action by its id and epoch")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET write_started_at = COALESCE(write_started_at, clock_timestamp()),
                   seen = 'UNKNOWN', expires_at = CASE WHEN wanted = 'GONE' THEN expires_at END,
                   updated_at = clock_timestamp()
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
               AND leased_until > clock_timestamp() + make_interval(secs => :margin)
               AND ((write_started_at IS NOT NULL AND wanted = 'PRESENT') OR expires_at IS NULL OR expires_at > clock_timestamp())
            """, nativeQuery = true)
    int beginWrite(@Param("id") UUID id, @Param("epoch") long epoch, @Param("margin") long marginSeconds);

    /** What {@link MessageRule} reads of a live action. */
    interface LiveRow {
        String getKind();

        String getWanted();

        long getEpoch();

        int getAttempts();

        int getMaxAttempts();

        boolean getWriteStarted();

        String getSeen();

        @Nullable
        Instant getLeasedUntil();

        @Nullable
        Instant getExpiresAt();

        boolean getCheckPending();

        boolean getRestored();

        Instant getNow();
    }

    String LIVE = """
            SELECT kind AS "kind", wanted AS "wanted", seen AS "seen", lease_epoch AS "epoch", attempts AS "attempts", max_attempts AS "maxAttempts",
                   write_started_at IS NOT NULL AS "writeStarted", leased_until AS "leasedUntil",
                   expires_at AS "expiresAt", restore_outcome IS NOT DISTINCT FROM 'PENDING' AS "checkPending",
                   restore_outcome IS NOT NULL AS "restored", clock_timestamp() AS "now"
              FROM agent_action
            """;

    interface RefRow {
        UUID getId();

        @Nullable
        Long getWorkspaceId();

        String getKind();

        String getIdempotencyKey();
    }

    /** What names a live action, read without a lock: these values never change. */
    @WorkspaceAgnostic("Names one live action by its id, before its end holds the row that it serves")
    @Query(value = """
            SELECT id AS "id", workspace_id AS "workspaceId", kind AS "kind", idempotency_key AS "idempotencyKey"
              FROM agent_action WHERE id = :id AND state IN ('ADMITTED', 'EXECUTING') AND kind IN (:kinds)
            """, nativeQuery = true)
    Optional<RefRow> findRef(@Param("id") UUID id, @Param("kinds") Collection<String> kinds);

    /** Locks the action while the attempt of {@code epoch} still holds it; empty when another claim or an end took it. */
    @WorkspaceAgnostic("Settles one claimed action by its id and epoch")
    @Query(
            value = LIVE + " WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING' FOR UPDATE",
            nativeQuery = true)
    Optional<LiveRow> lockHeld(@Param("id") UUID id, @Param("epoch") long epoch);

    /** Locks an action that {@link #findStale} found, if it is still live. */
    @WorkspaceAgnostic("The reaper ends stale actions of every workspace")
    @Query(
            value = LIVE + " WHERE id = :id AND state IN ('ADMITTED', 'EXECUTING') AND " + KNOWN_KIND + " FOR UPDATE",
            nativeQuery = true)
    Optional<LiveRow> lockLive(@Param("id") UUID id, @Param("kinds") Collection<String> kinds);

    /**
     * Ends the action. An action that ends {@code DONE} under a pending restore check answers that check: the write is
     * confirmed. The epoch alone fences the result, so a late confirmation still counts and retires any check token.
     */
    @WorkspaceAgnostic("Settles one locked action by its id and epoch")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action
                 SET state = :state, stop_reason = :reason, seen = :seen, leased_until = NULL,
                     payload = CASE WHEN :state = 'UNCERTAIN' THEN\s""" + UNPROVEN_PAYLOAD + """
                       END,
                     readback_ref = COALESCE(CAST(:ref AS varchar), readback_ref),
                     restore_outcome = CASE WHEN restore_outcome = 'PENDING' THEN 'FOUND' ELSE restore_outcome END,
                     check_after = NULL, check_leased_until = NULL, check_token = NULL,
                     ended_at = clock_timestamp(), updated_at = clock_timestamp()
               WHERE id = :id AND lease_epoch = :epoch
              RETURNING id, workspace_id, kind, idempotency_key, wanted, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> end(
            @Param("id") UUID id,
            @Param("epoch") long epoch,
            @Param("state") String state,
            @Param("reason") String reason,
            @Param("seen") String seen,
            @Param("ref") @Nullable String readbackRef);

    /**
     * Lets the action wait for its next attempt, or for its restore check, which is then due now. With its write mark it
     * stays executing until the lease runs out, because an admitted action has no mark. A check takes it only after the
     * lease, so that lease ends now.
     *
     * <p>Only the head of a lane is claimed, so a wait that moves the expiry moves it for the head and for each admitted
     * action of the lane, except one that has already expired. The head can expire during its attempt. The new expiry
     * leaves at least one more wait after the next attempt, because each claim comes a little after it is due. {@code
     * SKIP LOCKED} keeps this transaction, which holds the head, from waiting for another writer of the lane; the next
     * wait then moves the action that it left out.
     */
    @WorkspaceAgnostic("Settles one locked action by its id and epoch, and moves the expiry of its lane")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action
                 SET state = CASE WHEN :#{#p.keepsMark()} THEN 'EXECUTING' ELSE 'ADMITTED' END,
                     write_started_at = CASE WHEN :#{#p.keepsMark()} THEN write_started_at END, seen = :#{#p.seen()},
                     leased_until = CASE WHEN :#{#p.keepsMark()}
                       THEN clock.now + make_interval(secs => CASE WHEN :#{#p.toCheck()} THEN 0 ELSE :#{#p.after()} END) END,
                     attempts = CASE WHEN :#{#p.counts()} THEN attempts ELSE attempts - 1 END,
                     next_attempt_at = clock.now + make_interval(secs => :#{#p.after()}),
                     check_after = CASE WHEN :#{#p.toCheck()} THEN clock.now ELSE check_after END,
                     expires_at = CASE WHEN :#{#p.movesExpiry()} AND expires_at > clock.now
                       THEN GREATEST(expires_at, clock.now + make_interval(secs => :#{#p.after()}))
                         + make_interval(secs => :#{#p.after()}) ELSE expires_at END,
                     updated_at = clock.now
                FROM (SELECT clock_timestamp() AS now) clock
               WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
              RETURNING id, workspace_id, kind, idempotency_key, wanted, state, stop_reason, readback_ref),
            moved AS (
              UPDATE agent_action follower
                 SET expires_at = GREATEST(follower.expires_at, clock_timestamp() + make_interval(secs => :#{#p.after()}))
                       + make_interval(secs => :#{#p.after()}),
                     updated_at = clock_timestamp()
                FROM (SELECT waiting.id FROM agent_action head
                        JOIN agent_action waiting ON waiting.lane_key = head.lane_key AND waiting.id <> head.id
                         AND waiting.workspace_id IS NOT DISTINCT FROM head.workspace_id
                       WHERE :#{#p.movesExpiry()} AND head.id = :id AND head.lease_epoch = :epoch
                         AND head.state = 'EXECUTING' AND waiting.state = 'ADMITTED'
                         AND waiting.expires_at > clock_timestamp()
                         FOR NO KEY UPDATE OF waiting SKIP LOCKED) valid
               WHERE follower.id = valid.id)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> pause(@Param("id") UUID id, @Param("epoch") long epoch, @Param("p") Pause pause);

    /**
     * How an attempt waits.
     *
     * @param after the seconds until the next attempt
     * @param toCheck whether its restore check decides first
     * @param movesExpiry whether the wait moves its expiry and that of the other admitted actions of its lane
     */
    record Pause(long after, boolean keepsMark, boolean counts, String seen, boolean toCheck, boolean movesExpiry) {}

    /**
     * Up to {@code limit} actions that can no longer run: expired before they started or before a lost lease wrote
     * anything, or lost their lease when no other attempt may follow. No other attempt of a removal follows its expiry.
     * {@link ActionStore#endStale} ends each one in its own transaction. While the restore barrier is up nothing is
     * stale: each live action waits for its check or for the lift, and then the usual outbox rules end it.
     */
    @WorkspaceAgnostic("The reaper finds stale actions of every workspace")
    @Query(value = """
            SELECT id FROM agent_action
             WHERE\s""" + KNOWN_KIND + """
               AND\s""" + RestoreBarrier.DOWN + """
               AND restore_outcome IS DISTINCT FROM 'PENDING'
               AND ((state = 'ADMITTED' AND expires_at <= clock_timestamp())
                 OR (state = 'EXECUTING' AND leased_until <= clock_timestamp()
                     AND (attempts >= max_attempts OR wanted = 'NOT_SENT' OR (write_started_at IS NOT NULL AND kind IN (:atMostOnce))
                       OR ((write_started_at IS NULL OR wanted = 'GONE') AND expires_at <= clock_timestamp()))))
             ORDER BY id LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findStale(
            @Param("atMostOnce") Collection<String> atMostOnceKinds,
            @Param("kinds") Collection<String> kinds,
            @Param("limit") int limit);

    interface UnprovenRow {
        UUID getId();

        String getIdempotencyKey();

        String getSource();

        String getPayload();

        Instant getEndedAt();
    }

    String UNPROVEN = """
            SELECT id AS "id", idempotency_key AS "idempotencyKey", CAST(action_source->'source' AS text) AS "source",
              CAST(payload AS text) AS "payload", ended_at AS "endedAt"
            FROM agent_action
            WHERE workspace_id = :workspaceId AND kind = 'INTEGRATION' AND state = 'UNCERTAIN' AND payload IS NOT NULL
              AND action_source->'source'->'owner'->>'connection' = CAST(:connectionId AS text)
            """;

    /** The uncertain actions of one connection that an admin can still look up, oldest first. Ids are in time order. */
    @Query(value = UNPROVEN + """
              AND (CAST(:after AS uuid) IS NULL OR id > CAST(:after AS uuid)) ORDER BY id LIMIT :limit
            """, nativeQuery = true)
    List<UnprovenRow> unproven(long workspaceId, long connectionId, @Nullable UUID after, int limit);

    @Query(value = UNPROVEN + " AND id = :id", nativeQuery = true)
    Optional<UnprovenRow> unproven(long workspaceId, long connectionId, UUID id);

    /** Records what a later look at the provider proved. Empty when another look was faster or the payload is gone. */
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action SET state = :state, stop_reason = :reason, payload = NULL,
                     seen = CASE WHEN :state = 'DONE' THEN wanted WHEN wanted = 'GONE' THEN 'PRESENT' ELSE 'NOTHING' END,
                     readback_ref = CAST(:ref AS varchar), updated_at = clock_timestamp()
               WHERE workspace_id = :workspaceId AND id = :id AND kind = 'INTEGRATION' AND state = 'UNCERTAIN'
                 AND payload IS NOT NULL
              RETURNING id, workspace_id, kind, idempotency_key, wanted, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> prove(long workspaceId, UUID id, String state, String reason, @Nullable String ref);

    /** After the usual retention, nobody can look up an uncertain action. Its key stays, so it is never sent again. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The retention sweep clears the payloads of every workspace")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET payload = NULL, updated_at = clock_timestamp()
             WHERE kind = 'INTEGRATION' AND state = 'UNCERTAIN' AND payload IS NOT NULL
               AND ended_at < clock_timestamp() - make_interval(days => :days)
            """, nativeQuery = true)
    int clearUnprovenBefore(@Param("days") int retentionDays);

    /** Waits for an in-flight settlement before checking which scoped outcomes can be forgotten. */
    @Query(
            value =
                    "SELECT id FROM agent_action WHERE workspace_id=:workspaceId AND idempotency_key IN (:keys) ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockByKeys(@Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    /** Drops only terminal outcomes of the scoped source keys; live actions still settle, and a removal stays known. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            DELETE FROM agent_action
             WHERE workspace_id = :workspaceId AND idempotency_key IN (:keys) AND ended_at IS NOT NULL
               AND wanted <> 'GONE'
            """, nativeQuery = true)
    void deleteEndedByKeys(@Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The retention sweep deletes ended actions of every workspace")
    @Modifying
    @Query(value = """
            DELETE FROM agent_action
             WHERE ended_at < clock_timestamp() - make_interval(days => :days)
               AND NOT (kind='INTEGRATION' AND state='UNCERTAIN' AND uncertainty_resolution IS NULL)
               AND NOT (""" + RECORD_OF_A_COMMENT + """
               )
               AND NOT (""" + UNRESOLVED_WORK_WRITE + """
               )
            """, nativeQuery = true)
    int deleteEndedBefore(@Param("days") int retentionDays);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "DELETE FROM agent_action WHERE workspace_id=:workspace AND native_recipient IS NOT NULL AND (native_recipient->>'subject')=(CAST(:recipient AS jsonb)->>'subject') AND native_recipient=CAST(:recipient AS jsonb)",
            nativeQuery = true)
    int eraseRecipient(@Param("workspace") long workspaceId, @Param("recipient") String recipient);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM agent_action WHERE workspace_id=:workspace", nativeQuery = true)
    int eraseWorkspace(@Param("workspace") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM agent_action WHERE workspace_id=:workspace AND kind IN (:kinds)", nativeQuery = true)
    int eraseKinds(@Param("workspace") long workspaceId, @Param("kinds") List<String> kinds);

    @Query(value = """
        SELECT CAST(id AS text) AS id, state, CASE
            WHEN state = 'ADMITTED' AND next_attempt_at > clock_timestamp()
                AND (expires_at IS NULL OR expires_at > clock_timestamp())
            THEN LEAST(next_attempt_at, expires_at)
            WHEN state = 'EXECUTING' AND next_attempt_at > updated_at
                AND leased_until > clock_timestamp()
            THEN leased_until END AS "futureDueAt"
          FROM agent_action WHERE state IN ('ADMITTED', 'EXECUTING')
           AND (workspace_id IN (:workspaceIds) OR workspace_id IS NULL)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(@Param("workspaceIds") List<Long> workspaceIds);

    /** Both the queue time and the release time use the database clock. */
    @WorkspaceAgnostic("Compares a claimed action with the last release of the instance hold")
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_action a JOIN restore_barrier b ON b.lifted_at >= a.created_at
                WHERE a.id = :id)
            """, nativeQuery = true)
    boolean queuedBeforeRelease(@Param("id") UUID id);
}
