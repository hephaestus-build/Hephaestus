package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PlanEntryRepository extends Repository<PlanEntry, PlanEntry.Id> {
    PlanEntry save(PlanEntry entry);

    @Query("""
            SELECT e FROM PlanEntry e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<PlanEntry> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The items with an entry for a person in one of these states, in the order in which they are locked. */
    @Query("""
            SELECT DISTINCT e.id.itemId FROM PlanEntry e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.state IN :states
            ORDER BY e.id.itemId
            """)
    List<Long> itemsOf(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("states") Collection<Entry.State> states);

    @Query("""
            SELECT DISTINCT e.id.itemId FROM PlanEntry e
            WHERE e.workspaceId = :workspaceId AND e.reason IS NOT NULL
            """)
    List<Long> itemsWithReason(@Param("workspaceId") long workspaceId);
}
