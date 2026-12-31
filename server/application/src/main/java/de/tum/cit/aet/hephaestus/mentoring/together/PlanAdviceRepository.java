package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PlanAdviceRepository extends Repository<PlanAdvice, PlanAdvice.Id> {
    PlanAdvice save(PlanAdvice advice);

    @Modifying
    @Query("""
            DELETE FROM PlanAdvice a
            WHERE a.workspaceId = :workspaceId AND a.id.itemId = :itemId AND a.id.person = :person
            """)
    void forget(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("person") long person);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentoring.together.Advice(a.id.person, a.kind, a.text, a.until, a.n)
            FROM PlanAdvice a WHERE a.workspaceId = :workspaceId AND a.id.itemId = :itemId
            ORDER BY a.id.person
            """)
    List<Advice> read(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Query("""
            SELECT a FROM PlanAdvice a WHERE a.workspaceId = :workspaceId AND a.id.itemId = :itemId
            ORDER BY a.id.person
            """)
    List<PlanAdvice> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Query("""
            SELECT a.id.itemId FROM PlanAdvice a
            WHERE a.workspaceId = :workspaceId AND (a.text IS NOT NULL OR a.until IS NOT NULL)
            """)
    List<Long> itemsWithWords(@Param("workspaceId") long workspaceId);
}
