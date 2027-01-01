package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface PlanEntryRepository extends Repository<PlanEntry, PlanEntry.Id> {
    @Transactional
    PlanEntry save(PlanEntry entry);

    @Query("""
            SELECT e FROM PlanEntry e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<PlanEntry> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentoring.together.Entry(
                new de.tum.cit.aet.hephaestus.mentoring.together.EntryKey(e.id.problemId, e.id.person, e.id.place),
                e.state, e.held, e.receipt, e.owes, e.tookBack, e.unsure, e.elsewhere, e.reason, e.because)
            FROM PlanEntry e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<Entry> read(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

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
