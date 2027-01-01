package de.tum.cit.aet.hephaestus.actions.action;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The statements of the restore barrier: its one row, and the check state of each action that a restore left live. A
 * check never changes the epoch, attempts or write fence. A found or unprovable effect ends the action.
 *
 * <p>No check starts or ends an action while an attempt holds it under a live lease, by the executor's lease rule
 * ({@link AgentActionRepository#holds}). A confirmed write settles the check ({@link AgentActionRepository#end}).
 * Otherwise the check waits until the attempt releases its lease or the lease runs out.
 */
@Transactional(readOnly = true)
interface RestoreBarrierRepository extends Repository<AgentAction, UUID> {

    /** Whether the barrier holds the instance's sends now. It reads one row. */
    @WorkspaceAgnostic("Reads the instance's one barrier row")
    @Query(value = "SELECT NOT " + RestoreBarrier.DOWN, nativeQuery = true)
    boolean isUp();

    /** Locks the barrier row only if it was raised at {@code heldSince} and lifted at {@code liftedAt}. */
    @WorkspaceAgnostic("Locks the instance's one barrier row")
    @Query(value = """
            SELECT count(*) FROM (SELECT 1 FROM restore_barrier
             WHERE id = 1 AND held_since = :heldSince AND lifted_at = :liftedAt FOR UPDATE) b
            """, nativeQuery = true)
    int lockIfLifted(@Param("heldSince") Instant heldSince, @Param("liftedAt") Instant liftedAt);

    /** Raises the barrier now, also over a barrier that a backup restored up. Returns the barrier's time. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Writes the instance's one barrier row")
    @Query(value = """
            INSERT INTO restore_barrier (id, held_since, raised_for_restore_point)
            VALUES (1, clock_timestamp(), :raisedForRestorePoint)
            ON CONFLICT (id) DO UPDATE SET held_since = clock_timestamp(), lifted_at = NULL, lift_counts = NULL,
                raised_for_restore_point = EXCLUDED.raised_for_restore_point
            RETURNING held_since
            """, nativeQuery = true)
    Instant raise(@Param("raisedForRestorePoint") @Nullable Instant raisedForRestorePoint);

    /**
     * Gives every live action the barrier and its first outcome, replacing any earlier barrier. An unknown action
     * does not hold the lift. The update locks the rows in id order, as a
     * claim does that moves the actions of an account, so the two never wait for each other in a cycle. The removal of a
     * Slack reply and the correction of a comment on the work repeat, although their kinds are checked
     * ({@link ActionKind#restoreScopeRule(Wanted, FeedbackSendAction)}). A withdrawn action can never have written, so
     * it needs no check and ends after the lift.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A restore affects the live actions of every workspace")
    @Modifying
    @Query(value = """
            WITH locked AS MATERIALIZED (
              SELECT id, kind IN (:kinds) AS known,
                     CASE WHEN kind = 'SLACK_POST' AND wanted = 'GONE' THEN true
                          WHEN operation = 'RETRACT' THEN true ELSE false END AS repeats
                FROM agent_action WHERE state IN ('ADMITTED', 'EXECUTING') AND wanted <> 'NOT_SENT'
               ORDER BY id FOR UPDATE)
            UPDATE agent_action SET restore_barrier_at = :heldSince,
                   restore_outcome = CASE WHEN NOT locked.known THEN 'NOT_DECODED'
                                          WHEN locked.repeats THEN 'REPEATS' ELSE 'PENDING' END,
                   check_after = CASE WHEN locked.known AND NOT locked.repeats THEN clock_timestamp() END,
                   check_leased_until = NULL, check_token = NULL, checks = 0
             FROM locked WHERE agent_action.id = locked.id
            """, nativeQuery = true)
    int mark(@Param("heldSince") Instant heldSince, @Param("kinds") Collection<String> kinds);

    /**
     * Waits for a raise that is still marking actions. Lift's own statement then reads the marks: an UPDATE that waits
     * for a row lock reads its subqueries from the snapshot it started with. A lifted barrier is not locked, and a raise
     * over it is not in lift's snapshot either, so the next run sees it.
     */
    @WorkspaceAgnostic("Locks the instance's one barrier row")
    @Query(value = """
            SELECT count(*) FROM (SELECT 1 FROM restore_barrier
             WHERE id = 1 AND held_since IS NOT NULL AND lifted_at IS NULL FOR UPDATE) b
            """, nativeQuery = true)
    int lockForLift();

    /**
     * Lifts the barrier when no action waits for its check, and stores the count of each outcome. It holds only the
     * barrier row, which {@link #lockForLift()} took first in the same transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Writes the instance's one barrier row")
    @Modifying
    @Query(value = """
            UPDATE restore_barrier b SET lifted_at = clock_timestamp(), lift_counts = COALESCE((
                     SELECT jsonb_object_agg(o.restore_outcome, o.actions)
                       FROM (SELECT restore_outcome, count(*) AS actions FROM agent_action
                              WHERE restore_barrier_at = b.held_since GROUP BY restore_outcome) o), '{}'::jsonb)
             WHERE b.id = 1 AND b.held_since IS NOT NULL AND b.lifted_at IS NULL
               AND NOT EXISTS (SELECT 1 FROM agent_action WHERE restore_outcome = 'PENDING' AND kind IN (:kinds))
            """, nativeQuery = true)
    int lift(@Param("kinds") Collection<String> kinds);

    /**
     * Up to {@code limit} live actions of a suppressed kind that wait for the barrier to end them. An action under a
     * live lease waits until the attempt releases the lease or it runs out.
     */
    @WorkspaceAgnostic("The barrier ends the suppressed actions of every workspace")
    @Query(value = """
            SELECT id FROM agent_action
             WHERE restore_outcome = 'PENDING' AND kind IN (:suppress)
               AND (state <> 'EXECUTING' OR leased_until <= clock_timestamp())
             ORDER BY id LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findSuppressible(@Param("suppress") Collection<String> suppressKinds, @Param("limit") int limit);

    /**
     * Whether the barrier raised at {@code heldSince} still holds. The share lock keeps it so until the transaction
     * ends: a raise or a lift waits for it.
     */
    @WorkspaceAgnostic("Locks the instance's one barrier row")
    @Query(value = """
            SELECT count(*) FROM (SELECT 1 FROM restore_barrier
             WHERE id = 1 AND held_since = :heldSince AND lifted_at IS NULL FOR SHARE) b
            """, nativeQuery = true)
    int lockIfHolds(@Param("heldSince") Instant heldSince);

    /** Every action of a checked kind that waits for its check, for an instance admin who stops the checks. */
    @WorkspaceAgnostic("An instance admin stops the checks of every workspace")
    @Query(value = """
            SELECT id FROM agent_action
             WHERE restore_outcome = 'PENDING' AND restore_barrier_at = :heldSince AND kind IN (:check) ORDER BY id
            """, nativeQuery = true)
    List<UUID> findPendingChecks(@Param("heldSince") Instant heldSince, @Param("check") Collection<String> checkKinds);

    @WorkspaceAgnostic("Counts the pending actions of every workspace")
    @Query(
            value =
                    "SELECT count(*) FROM agent_action WHERE restore_outcome = 'PENDING' AND restore_barrier_at = :heldSince",
            nativeQuery = true)
    long countPending(@Param("heldSince") Instant heldSince);

    interface BarrierRow {
        @Nullable
        Instant getHeldSince();

        @Nullable
        Instant getLiftedAt();

        @Nullable
        Instant getRaisedForRestorePoint();

        @Nullable
        String getLiftCounts();
    }

    @WorkspaceAgnostic("Reads the instance's one barrier row")
    @Query(value = """
            SELECT held_since AS "heldSince", lifted_at AS "liftedAt",
                   raised_for_restore_point AS "raisedForRestorePoint", lift_counts::text AS "liftCounts"
              FROM restore_barrier WHERE id = 1
            """, nativeQuery = true)
    Optional<BarrierRow> findBarrier();

    interface OutcomeCount {
        String getOutcome();

        long getSends();
    }

    /** The actions that the barrier marked, by outcome, of the kinds that this build knows. */
    @WorkspaceAgnostic("An instance admin reads the sends of every workspace that a restore held")
    @Query(value = """
            SELECT restore_outcome AS "outcome", count(*) AS "sends" FROM agent_action
             WHERE restore_barrier_at = :heldSince AND kind IN (:kinds) GROUP BY restore_outcome
            """, nativeQuery = true)
    List<OutcomeCount> countMarked(@Param("heldSince") Instant heldSince, @Param("kinds") Collection<String> kinds);

    interface MarkedRow {
        UUID getId();

        String getKind();

        @Nullable
        String getOperation();

        String getOutcome();

        @Nullable
        String getReason();

        Instant getCreatedAt();

        @Nullable
        Long getWorkspaceId();
    }

    /** One page of the actions that the barrier marked, oldest first, after the position a client handed back. */
    @WorkspaceAgnostic("An instance admin reads the sends of every workspace that a restore held")
    @Query(value = """
            SELECT id AS "id", kind AS "kind", operation AS "operation", restore_outcome AS "outcome",
                   restore_reason AS "reason", created_at AS "createdAt", workspace_id AS "workspaceId"
              FROM agent_action
             WHERE restore_barrier_at = :heldSince AND kind IN (:kinds)
               AND (CAST(:afterAt AS timestamptz) IS NULL
                 OR (created_at, id) > (CAST(:afterAt AS timestamptz), CAST(:afterId AS uuid)))
             ORDER BY created_at, id LIMIT :limit
            """, nativeQuery = true)
    List<MarkedRow> findMarked(
            @Param("heldSince") Instant heldSince,
            @Param("kinds") Collection<String> kinds,
            @Param("afterAt") @Nullable Instant afterAt,
            @Param("afterId") @Nullable UUID afterId,
            @Param("limit") int limit);

    /** Ends one live action whose effect no provider can prove. It is never sent again. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Ends one action by its id")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action SET state = 'UNCERTAIN', stop_reason = 'RESTORE_UNPROVEN', seen = 'UNKNOWN',
                     restore_outcome = :outcome,
                     restore_reason = CAST(:reason AS text),
                     check_after = NULL, check_leased_until = NULL, check_token = NULL, payload = NULL,
                     leased_until = NULL, ended_at = clock_timestamp(), updated_at = clock_timestamp()
               WHERE id = :id AND restore_outcome = 'PENDING' AND state IN ('ADMITTED', 'EXECUTING')
                 AND (CAST(:token AS uuid) IS NULL OR check_token = :token)
                 AND (state <> 'EXECUTING' OR leased_until <= clock_timestamp())
              RETURNING id, workspace_id, kind, idempotency_key, wanted, state, stop_reason, readback_ref)
            """ + AgentActionRepository.ENDED, nativeQuery = true)
    Optional<AgentActionRepository.SettledRow> endUnproven(
            @Param("id") UUID id,
            @Param("outcome") String outcome,
            @Param("token") @Nullable UUID token,
            @Param("reason") @Nullable String reason);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO restore_target_read (workspace_id, provider_target, barrier_held_since, read_at)
        VALUES (:workspaceId, :providerTarget, :heldSince, clock_timestamp())
        ON CONFLICT (workspace_id, provider_target, barrier_held_since) DO NOTHING
        """, nativeQuery = true)
    int recordTargetRead(
            @Param("workspaceId") long workspaceId,
            @Param("providerTarget") String providerTarget,
            @Param("heldSince") Instant barrierHeldSince);

    interface CheckRow {
        UUID getId();

        @Nullable
        Long getWorkspaceId();

        String getKind();

        String getIdempotencyKey();

        String getDeliveryKey();

        Instant getBarrierHeldSince();

        String getPayload();

        @Nullable
        String getReadbackRef();

        @Nullable
        String getNativeRecipient();

        UUID getToken();

        int getChecks();

        boolean getMayHaveWritten();
    }

    /**
     * Takes up to {@code limit} due checks under a check lease. A check reads only, so it ignores lanes: two actions of
     * one lane can be checked at once, and an action that holds its lane holds no check. It starts no check while a
     * migration runs, as no claim does ({@link MaintenanceBarrier}), nor while an attempt holds the action under a live
     * lease: a read could race the attempt's write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The barrier checks the actions of every workspace")
    @Query(value = """
            WITH due AS (
              SELECT d.id FROM agent_action d
               WHERE d.restore_outcome = 'PENDING' AND d.kind IN (:check) AND d.check_after <= clock_timestamp()
                 AND (d.check_leased_until IS NULL OR d.check_leased_until <= clock_timestamp())
                 AND (d.state <> 'EXECUTING' OR d.leased_until <= clock_timestamp())
                 AND\s""" + MaintenanceBarrier.LIFTED + """
                 AND\s""" + AgentActionRepository.KNOWN_KIND + """
               ORDER BY d.check_after, d.id
               LIMIT :limit
               FOR UPDATE OF d SKIP LOCKED)
            UPDATE agent_action c SET check_token = gen_random_uuid(), checks = c.checks + 1,
                   check_leased_until = clock_timestamp() + make_interval(secs => :lease)
              FROM due WHERE c.id = due.id
            RETURNING c.id AS "id", c.workspace_id AS "workspaceId", c.kind AS "kind",
              c.idempotency_key AS "idempotencyKey", c.delivery_key AS "deliveryKey",
              c.payload::text AS "payload", c.readback_ref AS "readbackRef",
              c.native_recipient::text AS "nativeRecipient", c.restore_barrier_at AS "barrierHeldSince",
              c.check_token AS "token", c.checks AS "checks",
              (c.write_started_at IS NOT NULL OR c.seen = 'UNKNOWN') AS "mayHaveWritten"
            """, nativeQuery = true)
    List<CheckRow> claim(
            @Param("limit") int limit,
            @Param("lease") long leaseSeconds,
            @Param("check") Collection<String> checkKinds,
            @Param("kinds") Collection<String> kinds);

    /** Ends the checked action: its effect exists. A held lease of a normal attempt keeps it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Settles one check by its action and token")
    @Query(value = """
            WITH ended AS (
              UPDATE agent_action SET state = 'DONE', stop_reason = 'COMPLETED', seen = wanted, restore_outcome = 'FOUND',
                     readback_ref = COALESCE(CAST(:ref AS varchar), readback_ref), check_after = NULL,
                     check_leased_until = NULL, check_token = NULL, payload = NULL, leased_until = NULL,
                     ended_at = clock_timestamp(), updated_at = clock_timestamp()
               WHERE id = :id AND check_token = :token AND restore_outcome = 'PENDING'
                 AND (state <> 'EXECUTING' OR leased_until <= clock_timestamp())
              RETURNING id, workspace_id, kind, idempotency_key, wanted, state, stop_reason, readback_ref)
            """ + AgentActionRepository.ENDED, nativeQuery = true)
    Optional<AgentActionRepository.SettledRow> found(
            @Param("id") UUID id, @Param("token") UUID token, @Param("ref") @Nullable String readbackRef);

    /** Records a check that leaves the action to run after the lift: {@code ABSENT} or {@code LOCATED}. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Settles one check by its action and token")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET restore_outcome = :outcome, check_after = NULL, check_leased_until = NULL,
                   check_token = NULL, updated_at = clock_timestamp()
             WHERE id = :id AND check_token = :token AND restore_outcome = 'PENDING'
            """, nativeQuery = true)
    int decided(@Param("id") UUID id, @Param("token") UUID token, @Param("outcome") String outcome);

    /** Keeps the action waiting for its check, which runs again after {@code after}. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Settles one check by its action and token")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET check_after = clock_timestamp() + make_interval(secs => :after),
                   check_leased_until = NULL, check_token = NULL
             WHERE id = :id AND check_token = :token AND restore_outcome = 'PENDING'
            """, nativeQuery = true)
    int unknown(@Param("id") UUID id, @Param("token") UUID token, @Param("after") long afterSeconds);
}
