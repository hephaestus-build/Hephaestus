package de.tum.cit.aet.hephaestus.actions.silentmode;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
interface SilentModeRepository extends Repository<SilentMode, Long> {
    @Query(value = "SELECT COALESCE((SELECT engaged FROM silent_mode WHERE id = 1), TRUE)", nativeQuery = true)
    boolean readEngaged();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.actions.silentmode.SilentModeState(
                s.engaged, s.reason, s.changedAt, s.changedByAccountId, s.revision)
            FROM SilentMode s WHERE s.id = 1
            """)
    Optional<SilentModeState> findState();

    /** One statement, so a change to off that runs at the same time cannot win against it. */
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (id, engaged, reason, changed_at, changed_by_account_id)
            VALUES (1, TRUE, :reason, :changedAt, :actor)
            ON CONFLICT (id) DO UPDATE SET engaged = TRUE, reason = EXCLUDED.reason, changed_at = EXCLUDED.changed_at,
                changed_by_account_id = EXCLUDED.changed_by_account_id, revision = gen_random_uuid()
            """, nativeQuery = true)
    void turnOn(
            @Param("reason") @Nullable String reason,
            @Param("changedAt") Instant changedAt,
            @Param("actor") long actor);

    /** Returns 0 when another change came first. */
    @Modifying
    @Query(value = """
            UPDATE silent_mode SET engaged = FALSE, reason = NULL, changed_at = :changedAt,
                changed_by_account_id = :actor, revision = gen_random_uuid()
            WHERE id = 1 AND revision = :expected
            """, nativeQuery = true)
    int turnOff(@Param("expected") UUID expected, @Param("changedAt") Instant changedAt, @Param("actor") long actor);

    /** The first change of an instance without a row. Returns 0 when another change came first. */
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (id, engaged, changed_at, changed_by_account_id)
            VALUES (1, FALSE, :changedAt, :actor) ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    int insertOff(@Param("changedAt") Instant changedAt, @Param("actor") long actor);

    /** Returns 0 when silent mode is on already. */
    @Modifying
    @Query(value = """
            UPDATE silent_mode SET engaged = TRUE, reason = :reason, changed_at = :changedAt,
                changed_by_account_id = NULL, revision = gen_random_uuid()
            WHERE id = 1 AND NOT engaged
            """, nativeQuery = true)
    int turnOnIfOff(@Param("reason") String reason, @Param("changedAt") Instant changedAt);

    /** Gives silent mode, which is on, a new revision. It stays on. A missing row is stored as on. */
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (id) VALUES (1)
            ON CONFLICT (id) DO UPDATE SET engaged = TRUE, revision = gen_random_uuid()
            """, nativeQuery = true)
    void renewRevision();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.actions.silentmode.EmergencyStopState(
                s.stoppedAt, s.releasedAt, s.revision)
            FROM SilentMode s WHERE s.id = 1
            """)
    Optional<EmergencyStopState> findStop();

    /** A missing row is stored with silent mode on, as it reads. Returns 0 when the instance is stopped already. */
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (id, stopped_at) VALUES (1, :at)
            ON CONFLICT (id) DO UPDATE SET stopped_at = EXCLUDED.stopped_at, released_at = NULL,
                revision = gen_random_uuid()
            WHERE silent_mode.stopped_at IS NULL OR silent_mode.released_at IS NOT NULL
            """, nativeQuery = true)
    int stop(@Param("at") Instant at);

    /** Returns 0 when another change came first. */
    @Modifying
    @Query(value = """
            UPDATE silent_mode SET released_at = :at, revision = gen_random_uuid()
            WHERE id = 1 AND revision = :expected AND stopped_at IS NOT NULL AND released_at IS NULL
            """, nativeQuery = true)
    int release(@Param("expected") @Nullable UUID expected, @Param("at") Instant at);
}
