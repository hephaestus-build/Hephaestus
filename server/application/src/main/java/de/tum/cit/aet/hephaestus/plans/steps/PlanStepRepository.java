package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * One person's own changes, and the programs that this person sees. Each call needs the person bound ({@code
 * OwnerScope.ofJob}). Without it, both show no row.
 */
@Transactional(readOnly = true)
interface PlanStepRepository extends Repository<PlanStep, UUID> {

    /**
     * A published program that the person sees.
     *
     * @param contactId the account of its contact
     * @param addedAt when an admin named the person, or null in a program for the whole workspace
     */
    record Seen(
            UUID programId,
            String document,
            @Nullable Long contactId,
            @Nullable Instant addedAt) {}

    record Changed(
            long workspaceId,
            UUID programId,
            String step,
            int daysLater,
            boolean leftOut,
            @Nullable Instant doneAt) {}

    /**
     * The published programs of the workspace that the bound person sees now. The database decides it
     * ({@code own_programs}), because the rows of a program answer only to a bound workspace.
     *
     * @param held the program to hold until the caller's transaction ends, so that nobody publishes, withdraws or deletes it
     *     or changes its people in the meantime. Null holds none
     */
    @NativeQuery("""
            SELECT p.program_id, CAST(p.document AS text), p.contact_id, p.added_at
            FROM public.own_programs(:workspaceId, CAST(:held AS uuid)) p
            """)
    List<Seen> findSeen(@Param("workspaceId") long workspaceId, @Param("held") @Nullable UUID held);

    @NativeQuery("""
            SELECT m.workspace_id, m.program_id, m.step_key, m.days_later, m.left_out, m.done_at
            FROM plan_step m
            WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId
            """)
    List<Changed> findOwn(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @WorkspaceAgnostic("The export of the account's own changes spans workspaces")
    @NativeQuery("""
            SELECT m.workspace_id, m.program_id, m.step_key, m.days_later, m.left_out, m.done_at
            FROM plan_step m
            WHERE m.account_id = :accountId
            ORDER BY m.workspace_id, m.program_id, m.step_key
            """)
    List<Changed> findOwnEverywhere(@Param("accountId") long accountId);

    /** A step that was already done keeps the time at which it became done. */
    @Transactional
    @Modifying
    @NativeQuery("""
            INSERT INTO plan_step AS own
                (id, account_id, program_id, step_key, workspace_id, days_later, left_out, done_at)
            VALUES (gen_random_uuid(), :accountId, :#{#change.programId()}, :#{#change.step()}, :#{#change.workspaceId()}, :#{#change.daysLater()},
                :#{#change.leftOut()}, CAST(:#{#change.doneAt()} AS timestamptz))
            ON CONFLICT (account_id, program_id, step_key) DO UPDATE SET
                days_later = EXCLUDED.days_later,
                left_out = EXCLUDED.left_out,
                done_at = CASE WHEN EXCLUDED.done_at IS NOT NULL THEN COALESCE(own.done_at, EXCLUDED.done_at) END
            """)
    int save(@Param("accountId") long accountId, @Param("change") Changed change);

    @Transactional
    @Modifying
    @NativeQuery("""
            DELETE FROM plan_step
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND program_id = :programId
              AND step_key = :step
            """)
    int delete(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("programId") UUID programId,
            @Param("step") String step);

    @WorkspaceAgnostic("The end of an account deletes its own changes in every workspace")
    @Transactional
    @Modifying
    @NativeQuery("DELETE FROM plan_step WHERE account_id = :accountId")
    int deleteAllOf(@Param("accountId") long accountId);
}
