package de.tum.cit.aet.hephaestus.context.commands.action;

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
 * The statements of {@link IssueActions} and {@link IssueRemovals}. The issues of product-feedback reports belong to the
 * instance, not to a workspace, so no row has one.
 */
@Transactional(readOnly = true)
interface IssueActionRepository extends Repository<AgentAction, UUID> {
    String COLUMNS = """
             a.id AS id, split_part(a.lane_key, ':', 2) AS report, a.idempotency_key AS "key", a.wanted AS wanted,
             a.state AS state,
             ((a.readback_ref IS NOT NULL AND (a.seen <> 'NOTHING'
                 OR (a.ended_at IS NULL AND a.write_started_at IS NOT NULL)))
               OR COALESCE(a.restore_outcome = 'PENDING' OR (a.restore_outcome = 'LOCATED'
                    AND (a.ended_at IS NULL OR a.readback_ref IS NOT NULL)), false)) AS "mayExist",
             a.stop_reason AS reason, a.readback_ref AS place, a.created_at AS "createdAt", a.ended_at AS "endedAt"
            """;

    /**
     * A removal ended with something left for an instance admin: the edit history of a scrubbed issue, or an issue that
     * Hephaestus could not find or scrub. {@code ABSENT} means that a complete search showed that nothing is left.
     */
    String STEP = " a.kind = 'FILE_ISSUE' AND a.wanted = 'GONE' AND a.ended_at IS NOT NULL"
            + " AND a.stop_reason IS DISTINCT FROM 'ABSENT' ";

    interface Row {
        UUID getId();

        String getReport();

        String getKey();

        String getWanted();

        String getState();

        boolean getMayExist();

        @Nullable
        String getReason();

        @Nullable
        String getPlace();

        Instant getCreatedAt();

        @Nullable
        Instant getEndedAt();
    }

    @WorkspaceAgnostic("Reads the report of one instance-owned issue action by its id")
    @Query(
            value = "SELECT split_part(lane_key, ':', 2) FROM agent_action WHERE id = :id AND kind = 'FILE_ISSUE'",
            nativeQuery = true)
    Optional<String> reportOf(@Param("id") UUID id);

    @WorkspaceAgnostic("Reads the instance-owned issue actions of named reports")
    @Query(value = "SELECT" + COLUMNS + """
              FROM agent_action a
             WHERE a.kind = 'FILE_ISSUE' AND split_part(a.lane_key, ':', 2) IN (:reports)
             ORDER BY a.id
            """, nativeQuery = true)
    List<Row> ofReports(@Param("reports") Collection<String> reports);

    @WorkspaceAgnostic("Locks the instance-owned issue actions of named reports and of one account")
    @Query(value = "SELECT" + COLUMNS + """
              FROM agent_action a
             WHERE a.kind = 'FILE_ISSUE' AND (split_part(a.lane_key, ':', 2) IN (:reports)
                OR a.subject_account_id = CAST(:account AS bigint))
             ORDER BY a.id
               FOR UPDATE
            """, nativeQuery = true)
    List<Row> lock(@Param("reports") Collection<String> reports, @Param("account") @Nullable Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Updates one claimed issue action by its id and epoch")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET readback_ref = CAST(:place AS text), updated_at = clock_timestamp()
             WHERE id = :id AND lease_epoch = :epoch AND state = 'EXECUTING' AND kind = 'FILE_ISSUE'
            """, nativeQuery = true)
    int keepPlace(@Param("id") UUID id, @Param("epoch") long epoch, @Param("place") @Nullable String place);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Updates one instance-owned issue action by its id")
    @Modifying
    @Query(value = """
            UPDATE agent_action SET readback_ref = :place, updated_at = clock_timestamp()
             WHERE id = :id AND kind = 'FILE_ISSUE' AND ended_at IS NULL
            """, nativeQuery = true)
    void keepCheckedPlace(@Param("id") UUID id, @Param("place") String place);

    /**
     * The wait after the lease lets a request that already left arrive before the removal looks. A live action can wait
     * for that already ({@link #replace}), so its next attempt does not come sooner. A row that waits for its restore
     * check counts as possibly written, because the backup can predate the mark, and so does one that the check found.
     * Once it ended, that needs a place: a refused publication drops its place, because its read found no issue.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Turns one instance-owned issue action into its removal by its id")
    @Modifying
    @Query(value = """
            UPDATE agent_action
               SET state = 'ADMITTED', wanted = 'GONE', wanted_revision = wanted_revision + 1, lane_key = :#{#r.lane()},
                   payload = CAST(:#{#r.payload()} AS jsonb), subject_account_id = NULL, native_recipient = NULL,
                   seen = CASE WHEN (ended_at IS NULL AND write_started_at IS NOT NULL)
                                 OR COALESCE(restore_outcome = 'PENDING' OR (restore_outcome = 'LOCATED'
                                      AND (ended_at IS NULL OR readback_ref IS NOT NULL)), false)
                               THEN 'UNKNOWN' ELSE seen END,
                   readback_ref = COALESCE(readback_ref, :#{#r.place()}), attempts = 0,
                   max_attempts = :#{#r.maxAttempts()},
                   next_attempt_at = GREATEST(CASE WHEN ended_at IS NULL THEN next_attempt_at END,
                     CASE WHEN leased_until IS NULL THEN clock_timestamp()
                       ELSE GREATEST(leased_until, clock_timestamp()) + make_interval(secs => :grace) END),
                   expires_at = clock_timestamp() + make_interval(secs => :#{#r.within()}), created_at = clock_timestamp(),
                   updated_at = clock_timestamp(), ended_at = NULL, stop_reason = NULL, write_started_at = NULL,
                   leased_until = NULL, restore_barrier_at = NULL, restore_outcome = NULL, restore_reason = NULL,
                   check_after = NULL, check_leased_until = NULL, check_token = NULL, checks = 0
             WHERE id = :id AND kind = 'FILE_ISSUE' AND wanted <> 'GONE'
            """, nativeQuery = true)
    int remove(@Param("id") UUID id, @Param("r") Removal removal, @Param("grace") long graceSeconds);

    /** What a removal writes. {@code within} is in seconds. */
    record Removal(String lane, String payload, String place, int maxAttempts, long within) {}

    /** The next attempt waits as after {@link #remove}, and the place stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Gives one instance-owned issue action a new wish by its id")
    @Modifying
    @Query(value = """
            UPDATE agent_action
               SET state = 'ADMITTED', wanted_revision = wanted_revision + 1, payload = CAST(:payload AS jsonb),
                   seen = CASE WHEN write_started_at IS NOT NULL THEN 'UNKNOWN' ELSE seen END, attempts = 0,
                   next_attempt_at = CASE WHEN leased_until IS NULL THEN clock_timestamp()
                     ELSE GREATEST(leased_until, clock_timestamp()) + make_interval(secs => :grace) END,
                   updated_at = clock_timestamp(), write_started_at = NULL, leased_until = NULL
             WHERE id = :id AND kind = 'FILE_ISSUE' AND wanted = 'PRESENT' AND ended_at IS NULL
               AND restore_outcome IS DISTINCT FROM 'PENDING'
            """, nativeQuery = true)
    int replace(@Param("id") UUID id, @Param("payload") String payload, @Param("grace") long graceSeconds);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Inserts one instance-owned removal; the idempotency key is unique across the instance")
    @Modifying
    @Query(value = """
            INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
              next_attempt_at, expires_at, created_at, updated_at, wanted, seen, readback_ref)
            VALUES (:id, 'FILE_ISSUE', :#{#r.lane()}, :key, :deliveryKey, 'ADMITTED', CAST(:#{#r.payload()} AS jsonb),
              :#{#r.maxAttempts()}, clock_timestamp(), clock_timestamp() + make_interval(secs => :#{#r.within()}),
              clock_timestamp(), clock_timestamp(), 'GONE', 'NOTHING', :#{#r.place()})
            ON CONFLICT (idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int addRemoval(
            @Param("id") UUID id,
            @Param("key") String key,
            @Param("deliveryKey") String deliveryKey,
            @Param("r") Removal removal);

    @Transactional
    @WorkspaceAgnostic("Deletes instance-owned issue actions by their ids")
    @Modifying
    @Query(value = "DELETE FROM agent_action WHERE id IN (:ids) AND kind = 'FILE_ISSUE'", nativeQuery = true)
    void delete(@Param("ids") Collection<UUID> ids);

    @WorkspaceAgnostic("Reads the places of the instance-owned removals that still run")
    @Query(value = """
            SELECT readback_ref FROM agent_action
             WHERE kind = 'FILE_ISSUE' AND wanted = 'GONE' AND ended_at IS NULL AND readback_ref IS NOT NULL
            """, nativeQuery = true)
    List<String> placesOfRunningRemovals();

    @WorkspaceAgnostic("Reads the removals that left a step for an instance admin")
    @Query(
            value = "SELECT" + COLUMNS + "FROM agent_action a WHERE" + STEP
                    + "ORDER BY a.ended_at DESC, a.id DESC LIMIT :limit",
            nativeQuery = true)
    List<Row> steps(@Param("limit") int limit);

    @WorkspaceAgnostic("Reads the named removals that left a step for an instance admin")
    @Query(value = "SELECT" + COLUMNS + "FROM agent_action a WHERE" + STEP + "AND a.id IN (:ids)", nativeQuery = true)
    List<Row> stepsAmong(@Param("ids") Collection<UUID> ids);

    @WorkspaceAgnostic("Counts the removals that left a step for an instance admin")
    @Query(value = "SELECT COUNT(*) FROM agent_action a WHERE" + STEP, nativeQuery = true)
    long countSteps();

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Marks the removals that left a step for an instance admin as announced")
    @Query(value = """
            WITH due AS (
              SELECT a.id FROM agent_action a WHERE""" + STEP + """
                AND a.announced_at IS NULL ORDER BY a.ended_at, a.id LIMIT :limit FOR UPDATE SKIP LOCKED)
            UPDATE agent_action a SET announced_at = clock_timestamp() FROM due WHERE a.id = due.id
            RETURNING a.id
            """, nativeQuery = true)
    List<UUID> announce(@Param("limit") int limit);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Deletes one removal that left a step for an instance admin")
    @Query(value = "DELETE FROM agent_action a WHERE" + STEP + "AND a.id = :id RETURNING" + COLUMNS, nativeQuery = true)
    Optional<Row> finishStep(@Param("id") UUID id);
}
