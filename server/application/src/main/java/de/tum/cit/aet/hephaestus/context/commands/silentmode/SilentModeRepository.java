package de.tum.cit.aet.hephaestus.context.commands.silentmode;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Silent mode covers the workspaces of one organization")
@Transactional(readOnly = true)
interface SilentModeRepository extends Repository<SilentMode, Long> {
    @Query(
            value =
                    "SELECT COALESCE((SELECT engaged FROM silent_mode WHERE organization_id = current_organization()), TRUE)",
            nativeQuery = true)
    boolean readEngaged();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeState(
                s.engaged, s.reason, s.changedAt, s.changedByAccountId, s.revision)
            FROM SilentMode s WHERE s.organizationId = :organizationId
            """)
    Optional<SilentModeState> findState(@Param("organizationId") long organizationId);

    /** One statement, so a change to off that runs at the same time cannot win against it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (organization_id, engaged, reason, changed_at, changed_by_account_id)
            VALUES (current_organization(), TRUE, :reason, :changedAt, :actor)
            ON CONFLICT (organization_id) DO UPDATE SET engaged = TRUE, reason = EXCLUDED.reason, changed_at = EXCLUDED.changed_at,
                changed_by_account_id = EXCLUDED.changed_by_account_id, revision = gen_random_uuid()
            """, nativeQuery = true)
    void turnOn(
            @Param("reason") @Nullable String reason,
            @Param("changedAt") Instant changedAt,
            @Param("actor") long actor);

    /**
     * Reads the emergency stop behind the lock that its change takes, so a stop cannot begin before this transaction
     * ends. Empty without a row: the stop is then off.
     */
    @Query(value = "SELECT engaged FROM emergency_stop WHERE id = 1 FOR SHARE", nativeQuery = true)
    Optional<Boolean> shareEmergencyStop();

    /**
     * Returns 0 when another change came first. The time moves only when silent mode was on: the outbox sends nothing
     * that was queued before it. It is from the clock of the database, as the times of the actions are.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE silent_mode SET engaged = FALSE, reason = NULL,
                changed_at = CASE WHEN engaged THEN clock_timestamp() ELSE changed_at END,
                changed_by_account_id = :actor, revision = gen_random_uuid()
            WHERE organization_id = current_organization() AND revision = :expected
            """, nativeQuery = true)
    int turnOff(@Param("expected") UUID expected, @Param("actor") long actor);

    /** The first change of an organization without a row. Returns 0 when another change came first. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO silent_mode (organization_id, engaged, changed_at, changed_by_account_id)
            VALUES (current_organization(), FALSE, clock_timestamp(), :actor) ON CONFLICT (organization_id) DO NOTHING
            """, nativeQuery = true)
    int insertOff(@Param("actor") long actor);

    /** The database checks the global stop or restore hold and clears attribution outside the actor's organization. */
    @Query(
            value = "SELECT public.silence_organizations(:reason, :at, CAST(:actor AS bigint), :renew)",
            nativeQuery = true)
    int silenceOrganizations(
            @Param("reason") String reason,
            @Param("at") Instant at,
            @Param("actor") @Nullable Long actor,
            @Param("renew") boolean renew);
}
