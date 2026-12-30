package de.tum.cit.aet.hephaestus.mentor.together;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PlanAdviceRepository extends Repository<PlanAdvice, PlanAdvice.Id> {
    PlanAdvice save(PlanAdvice advice);

    void delete(PlanAdvice advice);

    @Query("""
            SELECT a FROM PlanAdvice a WHERE a.workspaceId = :workspaceId AND a.id.itemId = :itemId
            ORDER BY a.id.person
            """)
    List<PlanAdvice> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);
}
