package de.tum.cit.aet.hephaestus.mentor.plan;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables show no row. */
interface MentoringPlanPersonRepository extends JpaRepository<MentoringPlanPerson, MentoringPlanPerson.Id> {
    record Named(UUID planId, MentoringPlanPerson.Role role, long accountId) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonRepository$Named(
            n.id.planId, n.id.role, n.id.accountId)
        FROM MentoringPlanPerson n WHERE n.workspaceId = :workspaceId AND n.id.planId = :planId
        ORDER BY n.id.accountId
        """)
    List<Named> findOfPlan(@Param("workspaceId") long workspaceId, @Param("planId") UUID planId);

    /** The person's own names, and the contact of each plan. It never returns who else is in an audience. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonRepository$Named(
            n.id.planId, n.id.role, n.id.accountId)
        FROM MentoringPlanPerson n WHERE n.workspaceId = :workspaceId
          AND (n.id.role = de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role.CONTACT
            OR (n.id.role = de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role.AUDIENCE
              AND n.id.accountId = :accountId))
        """)
    List<Named> findForMember(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Modifying
    @Query(value = """
        INSERT INTO mentoring_plan_person(plan_id, role, account_id, workspace_id, created_at)
        SELECT CAST(:planId AS uuid), CAST(:role AS varchar), account_id, :workspaceId, CAST(:now AS timestamptz)
        FROM unnest(CAST(:accountIds AS bigint[])) account_id
        ON CONFLICT (plan_id, role, account_id) DO NOTHING
        """, nativeQuery = true)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("planId") UUID planId,
            @Param("role") String role,
            @Param("accountIds") Long[] accountIds,
            @Param("now") Instant now);

    @Modifying
    @Query(value = """
        DELETE FROM mentoring_plan_person WHERE workspace_id = :workspaceId AND plan_id = :planId AND role = :role
          AND account_id <> ALL(CAST(:kept AS bigint[]))
        """, nativeQuery = true)
    int deleteAllBut(
            @Param("workspaceId") long workspaceId,
            @Param("planId") UUID planId,
            @Param("role") String role,
            @Param("kept") Long[] kept);

    @Modifying
    @Query("""
        DELETE FROM MentoringPlanPerson n
        WHERE n.workspaceId = :workspaceId AND n.id.planId = :planId AND n.id.role = :role
          AND n.id.accountId = :accountId
        """)
    int deleteOne(
            @Param("workspaceId") long workspaceId,
            @Param("planId") UUID planId,
            @Param("role") MentoringPlanPerson.Role role,
            @Param("accountId") long accountId);
}
