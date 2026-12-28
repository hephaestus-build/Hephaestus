package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * One person's own changes, and the plans that this person sees. Each call needs the person bound ({@code
 * OwnerScope.ofJob}). Without it, both show no row.
 */
interface MentoringPlanPersonMilestoneRepository
        extends Repository<MentoringPlanPersonMilestone, MentoringPlanPersonMilestone.Id> {

    /** A published plan that the person sees, and the account of its contact. */
    record Seen(
            UUID planId, String document, @Nullable Long contactId, int version, boolean inAudience, boolean homeNew) {}

    record Changed(
            long workspaceId,
            UUID planId,
            String milestone,
            int daysLater,
            boolean leftOut,
            @Nullable Instant doneAt) {}

    /**
     * The published plans of the workspace that the bound person sees now. The database decides it
     * ({@code own_mentoring_plans}), because the rows of a plan answer only to a bound workspace.
     *
     * @param held the plan to hold until the caller's transaction ends, so that nobody publishes, withdraws or deletes it
     *     or changes its people in the meantime. Null holds none
     */
    @NativeQuery("""
            SELECT p.plan_id, CAST(p.document AS text), p.contact_id, p.version, p.in_audience, p.home_new
            FROM public.own_mentoring_plans(:workspaceId, CAST(:held AS uuid)) p
            """)
    List<Seen> findSeen(@Param("workspaceId") long workspaceId, @Param("held") @Nullable UUID held);

    @NativeQuery("""
            SELECT EXISTS (
              SELECT FROM public.own_mentoring_plans(:workspaceId, CAST(NULL AS uuid)) p WHERE p.home_new
            )
            """)
    boolean hasNew(@Param("workspaceId") long workspaceId);

    @NativeQuery("""
            SELECT m.workspace_id, m.plan_id, m.milestone, m.days_later, m.left_out, m.done_at
            FROM mentoring_plan_person_milestone m
            WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId
            """)
    List<Changed> findOwn(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @WorkspaceAgnostic("The export of the account's own changes spans workspaces")
    @NativeQuery("""
            SELECT m.workspace_id, m.plan_id, m.milestone, m.days_later, m.left_out, m.done_at
            FROM mentoring_plan_person_milestone m
            WHERE m.account_id = :accountId
            ORDER BY m.workspace_id, m.plan_id, m.milestone
            """)
    List<Changed> findOwnEverywhere(@Param("accountId") long accountId);

    /** A milestone that was already done keeps the time at which it became done. */
    @Modifying
    @NativeQuery("""
            INSERT INTO mentoring_plan_person_milestone AS own
                (account_id, plan_id, milestone, workspace_id, days_later, left_out, done_at)
            VALUES (:accountId, :#{#change.planId()}, :#{#change.milestone()}, :#{#change.workspaceId()}, :#{#change.daysLater()},
                :#{#change.leftOut()}, CAST(:#{#change.doneAt()} AS timestamptz))
            ON CONFLICT (account_id, plan_id, milestone) DO UPDATE SET
                days_later = EXCLUDED.days_later,
                left_out = EXCLUDED.left_out,
                done_at = CASE WHEN EXCLUDED.done_at IS NOT NULL THEN COALESCE(own.done_at, EXCLUDED.done_at) END
            """)
    int save(@Param("accountId") long accountId, @Param("change") Changed change);

    @Modifying
    @NativeQuery("""
            DELETE FROM mentoring_plan_person_milestone
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND plan_id = :planId
              AND milestone = :milestone
            """)
    int delete(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("planId") UUID planId,
            @Param("milestone") String milestone);

    @Modifying
    @NativeQuery("""
            INSERT INTO mentoring_plan_seen AS seen (account_id, plan_id, version, workspace_id)
            SELECT :accountId, p.plan_id, p.version, :workspaceId
            FROM public.own_mentoring_plans(:workspaceId, :planId) p
            WHERE p.plan_id = :planId AND p.version = :version
            ON CONFLICT (account_id, plan_id) DO UPDATE SET version = EXCLUDED.version
            WHERE seen.workspace_id = :workspaceId AND seen.version < EXCLUDED.version
            """)
    void markSeen(long workspaceId, long accountId, UUID planId, int version);

    @Modifying
    @NativeQuery("""
            INSERT INTO mentoring_plan_person_milestone AS own
                (account_id, plan_id, milestone, workspace_id, days_later, left_out, done_at)
            VALUES (:accountId, :planId, :milestone, :workspaceId, 0, false, :now)
            ON CONFLICT (account_id, plan_id, milestone) DO UPDATE SET done_at = EXCLUDED.done_at
            WHERE own.workspace_id = :workspaceId AND NOT own.left_out AND own.done_at IS NULL
            """)
    void markDone(long workspaceId, long accountId, UUID planId, String milestone, Instant now);

    @Modifying
    @NativeQuery("""
            DELETE FROM mentoring_plan_person_milestone
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND plan_id = :planId
              AND milestone = :milestone AND done_at = :doneAt AND days_later = 0
            """)
    int clearDone(long workspaceId, long accountId, UUID planId, String milestone, Instant doneAt);

    @Modifying
    @NativeQuery("""
            UPDATE mentoring_plan_person_milestone SET done_at = NULL
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND plan_id = :planId
              AND milestone = :milestone AND done_at = :doneAt AND days_later > 0
            """)
    void undoDoneWithMovedDate(long workspaceId, long accountId, UUID planId, String milestone, Instant doneAt);
}
