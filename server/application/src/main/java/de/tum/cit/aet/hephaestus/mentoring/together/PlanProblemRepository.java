package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PlanProblemRepository extends Repository<PlanProblem, PlanProblem.Id> {
    PlanProblem save(PlanProblem problem);

    @Query("""
            SELECT p FROM PlanProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<PlanProblem> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Clears what the row copied out of statements. The rest of the row stays. */
    @Modifying
    @NativeQuery("""
            UPDATE feedback_plan_problem SET places = '{}', names = '{}'
            WHERE workspace_id = :workspaceId AND item_id = ANY(CAST(:itemIds AS bigint[]))
              AND problem_id = ANY(CAST(:problemIds AS uuid[])) AND (places <> '{}' OR names <> '{}')
            """)
    int forgetWords(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Long[] itemIds,
            @Param("problemIds") UUID[] problemIds);
}
