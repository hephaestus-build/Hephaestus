package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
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
}
