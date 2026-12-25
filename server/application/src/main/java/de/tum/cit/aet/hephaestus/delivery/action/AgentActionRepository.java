package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
 * The compare-and-set statements of the outbox. Every time is the database clock, so replicas with drifting clocks
 * agree on a lease. Every write after a claim names the claim's epoch and changes nothing when another claim took the
 * row. The trigger {@code guard_agent_action} refuses what {@link ActionState} does not allow.
 *
 * <p>During a rolling update, a newer replica may write a row that this build cannot decode: a kind that it does not
 * declare, or a known kind with a variant that its adapter does not declare ({@link ActionVariants}). The executor's
 * claims, the reaper and the backlog gauges select only {@link #DECODABLE} rows, so such a row stays as it is. The
 * retention sweep reads ended rows, which have no payload, and takes {@link ActionKind#names()}. An undecodable row
 * still holds its lane: the statements that look for a blocker do not filter. A statement of one claimed attempt (id
 * and epoch), a lane withdrawal, an erasure and a read of one lane or of named keys do not filter. A lane read that
 * skipped a newer build's row would let its caller enqueue under that row's generation.
 */
interface AgentActionRepository extends Repository<AgentAction, UUID> {

    /**
     * Whether this build can decode the row, for a live row (it has a payload): the JSON path of its kind in
     * {@code :decodable} ({@link ActionAdmission}) must select {@code {key, payload}}. A kind without a path, and a row
     * that the path does not select, give no match.
     */
    String DECODABLE = """
            jsonb_path_exists(jsonb_build_object('key', idempotency_key, 'payload', payload),
              CAST(CAST(:decodable AS jsonb) ->> kind AS jsonpath), '{}', true)
            """;

    String UNRESOLVED_WORK_WRITE = """
            state = 'UNCERTAIN' AND write_started_at IS NOT NULL AND uncertainty_resolution IS NULL
            AND starts_with(lane_key, 'work-target:') AND kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK')
            """;

    String LANE_AVAILABLE = """
        NOT EXISTS (
          SELECT 1 FROM agent_action b
          WHERE b.lane_key = candidate.lane_key AND b.id <> candidate.id
            AND (b.state = 'EXECUTING'
              OR (candidate.state = 'ADMITTED' AND b.id < candidate.id AND (
                (b.state IN ('PROPOSED', 'ADMITTED') AND NOT EXISTS (
                  SELECT 1 FROM agent_action proof
                   WHERE proof.workspace_id = candidate.workspace_id AND proof.lane_key = candidate.lane_key
                     AND proof.id::text = candidate.payload->>'reconciles'
                     AND proof.state = 'UNCERTAIN' AND proof.write_started_at IS NOT NULL
                     AND proof.kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK')
                     AND proof.uncertainty_resolution IS NULL))
                OR (b.state = 'UNCERTAIN' AND b.write_started_at IS NOT NULL
                  AND b.uncertainty_resolution IS NULL AND starts_with(b.lane_key, 'work-target:')
                  AND b.kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK')
                  AND b.id::text IS DISTINCT FROM candidate.payload->>'reconciles')))))
        AND NOT EXISTS (
          SELECT 1 FROM agent_action blocked
          WHERE candidate.kind = 'RETRACT_FEEDBACK' AND blocked.workspace_id = candidate.workspace_id
            AND blocked.id = CAST(candidate.payload->>'waitsForProofOf' AS uuid)
            AND blocked.state = 'UNCERTAIN' AND blocked.uncertainty_resolution IS NULL)
        """;

    String CLAIMED = """
            SELECT a.id AS "id", a.workspace_id AS "workspaceId", a.kind AS "kind", a.idempotency_key AS "idempotencyKey",
            a.delivery_key AS "deliveryKey",
            a.payload::text AS "payload", a.native_recipient::text AS "nativeRecipient", a.attempts AS "attempts", a.lease_epoch AS "epoch",
            a.write_started_at IS NOT NULL AS "writeStarted", a.readback_ref AS "readbackRef"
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
              updated_at AS "updatedAt"
            """;

    String ENDED = """
            SELECT id AS "id", workspace_id AS "workspaceId", kind AS "kind", idempotency_key AS "idempotencyKey",
              state AS "state", stop_reason AS "stopReason", readback_ref AS "readbackRef" FROM ended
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

    String START_HELD = """
            EXISTS (SELECT 1 FROM restore_barrier b WHERE b.held_since IS NOT NULL AND (b.lifted_at IS NULL OR\s""" + SCOPE_REQUIRES_CHECK + "))";

    @WorkspaceAgnostic("Inserts one action under its own workspace; the idempotency key is unique across the instance")
    @Query(value = """
            WITH inserted AS (
              INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                subject_account_id, native_recipient, max_attempts, next_attempt_at, expires_at, created_at, updated_at,
                restore_barrier_at, restore_outcome, check_after)
              SELECT :id, CAST(:workspaceId AS bigint), :kind, :laneKey, :key, :deliveryKey, 'ADMITTED', CAST(:payload AS jsonb),
                CAST(:subject AS bigint), CAST(:nativeRecipient AS jsonb), :maxAttempts, clock_timestamp() + make_interval(secs => :delay),
                CAST(:expiresAt AS timestamptz), clock_timestamp(), clock_timestamp(),
                b.held_since, CASE WHEN b.held_since IS NOT NULL THEN 'PENDING' END,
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
            @Param("providerTarget") @Nullable String providerTarget);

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
               WHERE candidate.id = :id AND candidate.state = 'ADMITTED' AND\s""" + DECODABLE + """
                 AND\s""" + MaintenanceBarrier.LIFTED + """
                 AND\s""" + RestoreBarrier.DOWN + """
                 AND candidate.restore_outcome IS DISTINCT FROM 'PENDING'
                 AND candidate.next_attempt_at <= clock_timestamp()
                 AND (candidate.expires_at IS NULL OR candidate.expires_at > clock_timestamp())
                 AND\s""" + LANE_AVAILABLE
                    + """
              RETURNING candidate.*)
            """ + CLAIMED
                    + " FROM a",
            nativeQuery = true)
    Optional<ClaimRow> claimById(
            @Param("id") UUID id, @Param("lease") long leaseSeconds, @Param("decodable") String decodable);

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @WorkspaceAgnostic("Reads a database-wide advisory lock and no table")
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    @WorkspaceAgnostic("The idempotency key is unique across the instance and names one action")
    @Query(value = "SELECT id FROM agent_action WHERE idempotency_key = :key", nativeQuery = true)
    Optional<UUID> findIdByIdempotencyKey(@Param("key") String idempotencyKey);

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
    }

    /**
     * The newest action of a lane; its owner reads it under the lock of the lane's domain row. An action that waits for
     * its next readback has its next attempt after its last update ({@link #reread}); a running claim does not.
     */
    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND lane_key = :lane
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestInLane(@Param("workspaceId") long workspaceId, @Param("lane") String laneKey);

    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestWithKeyPrefix(long workspaceId, String prefix);

    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
                AND created_at < :before
             ORDER BY created_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<LaneRow> newestWithKeyPrefixBefore(long workspaceId, String prefix, Instant before);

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
              AND waiting.kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK') AND jsonb_exists(waiting.payload, 'copyLane'))
        """, nativeQuery = true)
    Optional<BlockedWorkLanes> blockedWorkLanes();

    @Modifying
    @Query(value = """
            UPDATE agent_action SET uncertainty_resolution = :resolution
            WHERE workspace_id = :workspaceId AND id = :id AND\s""" + UNRESOLVED_WORK_WRITE, nativeQuery = true)
    int resolveUncertainty(long workspaceId, UUID id, String resolution);

    @Modifying
    @Query(value = """
            UPDATE agent_action SET uncertainty_resolution = 'ERASED'
            WHERE workspace_id = :workspaceId
              AND EXISTS (SELECT 1 FROM unnest(CAST(:prefixes AS text[])) AS owned(prefix)
                           WHERE starts_with(idempotency_key, owned.prefix))
              AND\s""" + UNRESOLVED_WORK_WRITE, nativeQuery = true)
    int resolveErased(long workspaceId, String[] prefixes);

    @WorkspaceAgnostic("A claim moves every action of the unclaimed account, whatever its workspace")
    @Modifying
    @Query(value = """
            WITH locked AS MATERIALIZED (
              SELECT id FROM agent_action WHERE subject_account_id = :unclaimed ORDER BY id FOR UPDATE)
            UPDATE agent_action AS moved SET subject_account_id = :claimed
            FROM locked WHERE moved.id = locked.id""", nativeQuery = true)
    int absorbAccount(long claimed, long unclaimed);

    /** The lease epoch of one action of a workspace: each claim raises it. */
    @Query(
            value = "SELECT lease_epoch FROM agent_action WHERE workspace_id = :workspaceId AND id = :id",
            nativeQuery = true)
    Optional<Long> leaseEpoch(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @Query(value = """
            SELECT * FROM agent_action
            WHERE workspace_id = :workspaceId AND id = :id AND subject_account_id = :accountId
              AND kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK')
            FOR UPDATE
            """, nativeQuery = true)
    Optional<AgentAction> lockCopyForRestore(long workspaceId, UUID id, long accountId);

    @Modifying
    @Query(value = """
            UPDATE agent_action
            SET state = 'CANCELLED', stop_reason = 'SUPERSEDED', payload = NULL, leased_until = NULL,
                check_leased_until = NULL, check_token = NULL, check_after = NULL,
                restore_outcome = CASE WHEN restore_outcome = 'PENDING' THEN 'LOCATED' ELSE restore_outcome END,
                ended_at = clock_timestamp(), updated_at = clock_timestamp()
            WHERE workspace_id = :workspaceId AND id = :id AND ended_at IS NULL AND write_started_at IS NULL
              AND kind IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK')
            """, nativeQuery = true)
    int replaceUnstartedCopy(long workspaceId, UUID id);

    /** The actions of a workspace under these keys. */
    @Query(value = LANE + """
              FROM agent_action WHERE workspace_id = :workspaceId AND idempotency_key IN (:keys)
            """, nativeQuery = true)
    List<LaneRow> findByKeys(@Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    /** Cancels the lane's actions that have not started; their owner withdrew them. */
    @Modifying
    @Query(value = """
            UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,
                   ended_at = clock_timestamp(), updated_at = clock_timestamp()
             WHERE workspace_id = :workspaceId AND lane_key = :lane AND state IN ('PROPOSED', 'ADMITTED')
               AND restore_outcome IS DISTINCT FROM 'PENDING'
            """, nativeQuery = true)
    int cancelPending(@Param("workspaceId") long workspaceId, @Param("lane") String laneKey);

    @Modifying
    @Query(value = """
            UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,
                   ended_at = clock_timestamp(), updated_at = clock_timestamp()
             WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
               AND state IN ('PROPOSED', 'ADMITTED') AND restore_outcome IS DISTINCT FROM 'PENDING'
            """, nativeQuery = true)
    int cancelPendingWithKeyPrefix(long workspaceId, String prefix);

    /** The most attempts of a live action of these kinds; 0 when none is live. */
    @WorkspaceAgnostic("One instance-wide maximum; it reads no content or identifiers")
    @Query(value = """
            SELECT COALESCE(MAX(attempts), 0) FROM agent_action
             WHERE kind IN (:kinds) AND state IN ('PROPOSED', 'ADMITTED', 'EXECUTING')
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

    @WorkspaceAgnostic("Inserts one action under its own workspace, already claimed by its caller")
    @Query(
            value = """
            WITH a AS (
              INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                subject_account_id, native_recipient, attempts, max_attempts, next_attempt_at, expires_at, lease_epoch, leased_until,
                created_at, updated_at)
              SELECT :id, CAST(:workspaceId AS bigint), :kind, :laneKey, :key, :deliveryKey, 'EXECUTING', CAST(:payload AS jsonb),
                CAST(:subject AS bigint), CAST(:nativeRecipient AS jsonb), 1, :maxAttempts, clock_timestamp(), CAST(:expiresAt AS timestamptz), 1,
                clock_timestamp() + make_interval(secs => :lease), clock_timestamp(), clock_timestamp()
               WHERE\s""" + MaintenanceBarrier.LIFTED + " AND NOT " + START_HELD + """
              ON CONFLICT (idempotency_key) DO NOTHING
              RETURNING *)
            """ + CLAIMED + " FROM a",
            nativeQuery = true)
    Optional<ClaimRow> insertExecuting(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("kind") String kind,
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
            @Param("providerTarget") @Nullable String providerTarget);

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
              FROM agent_action WHERE state IN ('PROPOSED', 'ADMITTED', 'EXECUTING') AND\s""" + DECODABLE + """
             GROUP BY kind, state
            """, nativeQuery = true)
    List<BacklogRow> backlog(@Param("decodable") String decodable);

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
     * the same moment. An at-most-once kind whose write may have started is never taken again; {@link #endLost}
     * ends it. An expired action is not taken, nor an expired one that lost its lease before any write; {@link
     * #endExpired} ends both. A lost lease whose write may have started is taken again to read back, expired or not.
     */
    @WorkspaceAgnostic("One executor claims the due lane heads of every workspace and of the instance")
    @Query(
            value = """
            WITH due AS (
              SELECT candidate.id FROM agent_action candidate
               WHERE\s""" + DECODABLE + """
                 AND\s""" + MaintenanceBarrier.LIFTED + """
                 AND\s""" + RestoreBarrier.DOWN + """
                 AND candidate.restore_outcome IS DISTINCT FROM 'PENDING'
                 AND ((candidate.state = 'ADMITTED' AND candidate.next_attempt_at <= clock_timestamp()
                       AND (candidate.expires_at IS NULL OR candidate.expires_at > clock_timestamp()))
                   OR (candidate.state = 'EXECUTING' AND candidate.leased_until <= clock_timestamp()
                       AND candidate.attempts < candidate.max_attempts
                       AND (candidate.write_started_at IS NULL OR candidate.kind NOT IN (:atMostOnce))
                       AND (candidate.write_started_at IS NOT NULL OR candidate.expires_at IS NULL
                         OR candidate.expires_at > clock_timestamp())))
                 AND\s""" + LANE_AVAILABLE
                    + """
               ORDER BY candidate.next_attempt_at, candidate.id
               LIMIT :limit
               FOR UPDATE OF candidate SKIP LOCKED),
            a AS (
              UPDATE agent_action c
                 SET state = 'EXECUTING', lease_epoch = c.lease_epoch + 1, attempts = c.attempts + 1,
                     leased_until = clock_timestamp() + make_interval(secs => :lease), updated_at = clock_timestamp()
                FROM due WHERE c.id = due.id
              RETURNING c.*)
            """ + CLAIMED
                    + " FROM a",
            nativeQuery = true)
    List<ClaimRow> claim(
            @Param("limit") int limit,
            @Param("lease") long leaseSeconds,
            @Param("atMostOnce") Collection<String> atMostOnceKinds,
            @Param("decodable") String decodable);

    /**
     * Locks the claim in its workspace before taking any source locks. Instance actions have a null workspace. An action
     * past its expiry that has not started is refused: its first write starts before {@code expires_at} or never.
     */
    @Query(value = """
            SELECT id FROM agent_action
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
               AND workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
               AND leased_until > clock_timestamp() + make_interval(secs => :margin)
               AND (write_started_at IS NOT NULL OR expires_at IS NULL OR expires_at > clock_timestamp())
             FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockForWrite(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("epoch") long epoch,
            @Param("margin") long marginSeconds);

    /**
     * Records that the provider call starts now. Refused when another claim took the action, when an erasure deleted
     * it, when less than {@code margin} of the lease is left: a reclaim must never overlap a call, or when the first
     * write would start after the action's expiry. The first write clears the expiry: a started action settles however
     * long that takes, also after a defer or a retry clears its write fence.
     */
    @WorkspaceAgnostic("Fences one claimed action by its id and epoch")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET write_started_at = COALESCE(write_started_at, clock_timestamp()),
                   expires_at = NULL, updated_at = clock_timestamp()
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
               AND leased_until > clock_timestamp() + make_interval(secs => :margin)
               AND (write_started_at IS NOT NULL OR expires_at IS NULL OR expires_at > clock_timestamp())
            """, nativeQuery = true)
    int beginWrite(@Param("id") UUID id, @Param("epoch") long epoch, @Param("margin") long marginSeconds);

    /**
     * Only a confirmed write can settle a pending restore check. The barrier itself can cause a cancellation, so
     * every other end returns the action to the check and refunds the attempt, as a deferral does. The epoch alone
     * fences the result: a late confirmation still counts and retires any check token.
     */
    @WorkspaceAgnostic("Settles one claimed action by its id and epoch")
    @Query(value = """
            WITH attempt AS (
              SELECT id AS action_id, restore_outcome = 'PENDING' AND CAST(:state AS text) <> 'DONE' AS held
                FROM agent_action WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING' FOR UPDATE),
            ended AS (
              UPDATE agent_action
                 SET state = CASE WHEN held THEN 'ADMITTED' ELSE :state END,
                     stop_reason = CASE WHEN held THEN NULL ELSE :reason END,
                     ended_at = CASE WHEN held THEN NULL ELSE clock_timestamp() END,
                     payload = CASE WHEN held THEN payload END,
                     attempts = CASE WHEN held THEN attempts - 1 ELSE attempts END,
                     write_started_at = CASE WHEN held THEN NULL ELSE write_started_at END,
                     readback_ref = COALESCE(CAST(:ref AS varchar), readback_ref),
                     restore_outcome = CASE WHEN held THEN 'PENDING' WHEN restore_outcome = 'PENDING' THEN 'FOUND'
                       ELSE restore_outcome END,
                     check_after = CASE WHEN held THEN clock_timestamp() END,
                     check_leased_until = CASE WHEN held THEN check_leased_until END,
                     check_token = CASE WHEN held THEN check_token END,
                     leased_until = NULL, updated_at = clock_timestamp()
                FROM attempt WHERE id = action_id
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> end(
            @Param("id") UUID id,
            @Param("epoch") long epoch,
            @Param("state") String state,
            @Param("reason") String reason,
            @Param("ref") @Nullable String readbackRef);

    /** A last retry or reread yields to a pending check just like an unconfirmed end in {@link #end}. */
    String RETRY_ATTEMPT = """
            WITH attempt AS (
              SELECT id AS action_id,
                     attempts >= max_attempts AND restore_outcome = 'PENDING' AS held,
                     attempts >= max_attempts AND restore_outcome IS DISTINCT FROM 'PENDING' AS exhausted
                FROM agent_action WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING' FOR UPDATE),
            ended AS (
              UPDATE agent_action
                 SET attempts = CASE WHEN held THEN attempts - 1 ELSE attempts END,
                     check_after = CASE WHEN held THEN clock_timestamp() ELSE check_after END,
                     ended_at = CASE WHEN exhausted THEN clock_timestamp() END,
                     payload = CASE WHEN exhausted THEN NULL ELSE payload END,
                     updated_at = clock_timestamp(),
            """;

    /**
     * Admits the action again after a proven retry, or ends it at its last attempt. A retry clears the write fence:
     * the provider proved it holds nothing.
     */
    @WorkspaceAgnostic("Settles one claimed action by its id and epoch")
    @Query(value = RETRY_ATTEMPT + """
                     state = CASE WHEN exhausted THEN 'FAILED' ELSE 'ADMITTED' END,
                     stop_reason = CASE WHEN exhausted THEN 'ATTEMPTS_EXHAUSTED' END,
                     write_started_at = CASE WHEN exhausted THEN write_started_at END,
                     next_attempt_at = clock_timestamp() + make_interval(secs => :after),
                     leased_until = NULL
                FROM attempt WHERE id = action_id
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> retry(@Param("id") UUID id, @Param("epoch") long epoch, @Param("after") long afterSeconds);

    /**
     * Keeps the action and its write fence, and lets the lease run out after {@code after}. The next claim then reads
     * the provider back before it writes again.
     */
    @WorkspaceAgnostic("Settles one claimed action by its id and epoch")
    @Query(value = RETRY_ATTEMPT + """
                     state = CASE WHEN held THEN 'ADMITTED' WHEN exhausted THEN 'UNCERTAIN' ELSE state END,
                     stop_reason = CASE WHEN exhausted THEN 'WRITE_UNCONFIRMED' END,
                     write_started_at = CASE WHEN held THEN NULL ELSE write_started_at END,
                     leased_until = CASE WHEN attempts >= max_attempts THEN NULL
                       ELSE clock_timestamp() + make_interval(secs => :after) END,
                     next_attempt_at = CASE WHEN exhausted THEN next_attempt_at
                       ELSE clock_timestamp() + make_interval(secs => :after) END
                FROM attempt WHERE id = action_id
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> reread(@Param("id") UUID id, @Param("epoch") long epoch, @Param("after") long afterSeconds);

    /**
     * Lets the action wait without spending the attempt. Admits it again when nothing was written. A {@code started}
     * write keeps its fence and its claim until the lease runs out, as in {@link #reread}: nobody could read the
     * provider back.
     */
    @WorkspaceAgnostic("Settles one claimed action by its id and epoch")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action
                 SET state = CASE WHEN :started THEN state ELSE 'ADMITTED' END, attempts = attempts - 1,
                     write_started_at = CASE WHEN :started THEN write_started_at END,
                     leased_until = CASE WHEN :started THEN clock_timestamp() + make_interval(secs => :after) END,
                     next_attempt_at = clock_timestamp() + make_interval(secs => :after), updated_at = clock_timestamp()
               WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING'
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> defer(
            @Param("id") UUID id,
            @Param("epoch") long epoch,
            @Param("after") long afterSeconds,
            @Param("started") boolean started);

    /**
     * Cancels what expired before it started, or expired after it lost its lease before any write: nothing reached the
     * provider, so no attempt may follow.
     */
    @WorkspaceAgnostic("The reaper ends expired actions of every workspace")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action SET state = 'CANCELLED',
                     stop_reason = CASE WHEN restore_outcome IS NULL THEN 'EXPIRED' ELSE 'RESTORE_HELD' END,
                     payload = NULL, leased_until = NULL,
                     ended_at = clock_timestamp(), updated_at = clock_timestamp()
               WHERE id = :id AND\s""" + DECODABLE + """
                 AND (state IN ('PROPOSED', 'ADMITTED')
                   OR (state = 'EXECUTING' AND leased_until <= clock_timestamp() AND write_started_at IS NULL))
                 AND expires_at <= clock_timestamp() AND restore_outcome IS DISTINCT FROM 'PENDING'
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> endExpired(@Param("id") UUID id, @Param("decodable") String decodable);

    /**
     * Ends an attempt whose lease expired when no other attempt may follow: the last attempt, or an at-most-once kind
     * whose write may have started.
     */
    @WorkspaceAgnostic("The reaper ends lost leases of every workspace")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action
                 SET state = CASE WHEN write_started_at IS NULL THEN 'FAILED' ELSE 'UNCERTAIN' END,
                     stop_reason = CASE WHEN write_started_at IS NULL THEN 'ATTEMPTS_EXHAUSTED'
                       ELSE 'LEASE_LOST_AFTER_WRITE' END,
                     payload = NULL, leased_until = NULL, ended_at = clock_timestamp(), updated_at = clock_timestamp()
               WHERE id = :id AND state = 'EXECUTING' AND\s""" + DECODABLE + """
                 AND leased_until <= clock_timestamp()
                 AND (attempts >= max_attempts OR (write_started_at IS NOT NULL AND kind IN (:atMostOnce)))
                 AND restore_outcome IS DISTINCT FROM 'PENDING'
              RETURNING id, workspace_id, kind, idempotency_key, state, stop_reason, readback_ref)
            """ + ENDED, nativeQuery = true)
    Optional<SettledRow> endLost(
            @Param("id") UUID id,
            @Param("atMostOnce") Collection<String> atMostOnceKinds,
            @Param("decodable") String decodable);

    /**
     * Up to {@code limit} actions that can no longer run: expired before they started or before a lost lease wrote
     * anything, or lost their lease when no other attempt may follow. {@link #endExpired} and {@link #endLost} end each
     * one in its own transaction. While the restore barrier is up nothing is stale: each live action waits for its check
     * or for the lift, and then the usual outbox rules end it.
     */
    @WorkspaceAgnostic("The reaper finds stale actions of every workspace")
    @Query(value = """
            SELECT id FROM agent_action
             WHERE\s""" + DECODABLE + """
               AND\s""" + RestoreBarrier.DOWN + """
               AND restore_outcome IS DISTINCT FROM 'PENDING'
               AND ((state IN ('PROPOSED', 'ADMITTED') AND expires_at <= clock_timestamp())
                 OR (state = 'EXECUTING' AND leased_until <= clock_timestamp()
                     AND (attempts >= max_attempts OR (write_started_at IS NOT NULL AND kind IN (:atMostOnce))
                       OR (write_started_at IS NULL AND expires_at <= clock_timestamp()))))
             ORDER BY id LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findStale(
            @Param("atMostOnce") Collection<String> atMostOnceKinds,
            @Param("decodable") String decodable,
            @Param("limit") int limit);

    /** Waits for an in-flight settlement before checking which scoped outcomes can be forgotten. */
    @Query(
            value =
                    "SELECT id FROM agent_action WHERE workspace_id=:workspaceId AND idempotency_key IN (:keys) ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockByKeys(@Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    interface ForgottenRow {
        String getIdempotencyKey();

        @Nullable
        String getReadbackRef();
    }

    /**
     * Drops only terminal outcomes of the scoped source keys; live actions still settle their receipts. Each dropped
     * row comes back, with its receipt when the provider confirmed the effect.
     */
    @Query(value = """
            DELETE FROM agent_action
             WHERE workspace_id = :workspaceId AND idempotency_key IN (:keys) AND ended_at IS NOT NULL
            RETURNING idempotency_key AS "idempotencyKey",
                      CASE WHEN state = 'DONE' THEN readback_ref END AS "readbackRef"
            """, nativeQuery = true)
    List<ForgottenRow> deleteEndedByKeys(
            @Param("workspaceId") long workspaceId, @Param("keys") Collection<String> keys);

    /**
     * Deletes ended actions of a known kind after retention, except Slack outcomes needed by their conversation and
     * replay key. A newer build's kind may keep its outcomes longer or shorter, so this build never decides it.
     */
    @WorkspaceAgnostic("The retention sweep deletes ended actions of every workspace")
    @Modifying
    @Query(value = """
            DELETE FROM agent_action
             WHERE ended_at < clock_timestamp() - make_interval(days => :days)
               AND kind IN (:kinds) AND kind <> 'SLACK_POST'
               AND NOT (""" + UNRESOLVED_WORK_WRITE + """
               )
            """, nativeQuery = true)
    int deleteEndedBefore(@Param("days") int retentionDays, @Param("kinds") Collection<String> kinds);

    @Modifying
    @Query(
            value =
                    "DELETE FROM agent_action WHERE workspace_id=:workspace AND native_recipient IS NOT NULL AND (native_recipient->>'subject')=(CAST(:recipient AS jsonb)->>'subject') AND native_recipient=CAST(:recipient AS jsonb)",
            nativeQuery = true)
    int eraseRecipient(@Param("workspace") long workspaceId, @Param("recipient") String recipient);

    @Modifying
    @Query(value = "DELETE FROM agent_action WHERE workspace_id=:workspace", nativeQuery = true)
    int eraseWorkspace(@Param("workspace") long workspaceId);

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
}
