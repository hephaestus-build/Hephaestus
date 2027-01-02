package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface PlanEntryRepository extends Repository<PlanEntry, PlanEntry.Id> {
    @Transactional
    PlanEntry save(PlanEntry entry);

    @Query("""
            SELECT e FROM PlanEntry e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.state = :state
                AND e.receipt IS NOT NULL AND e.tookBack = false
            ORDER BY e.id.itemId, e.id.problemId
            """)
    List<PlanEntry> delivered(long workspaceId, long accountId, Entry.State state);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT e FROM PlanEntry e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.id.place = :place
                AND e.receipt = :receipt
            ORDER BY e.id.itemId, e.id.problemId
            """)
    List<PlanEntry> holdReceipt(long workspaceId, long accountId, Place place, String receipt);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            UPDATE PlanEntry e SET e.pageReadAt = :at
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId
                AND e.id IN :ids AND e.pageReadAt IS NULL
            """)
    void opened(long workspaceId, long accountId, Collection<PlanEntry.Id> ids, Instant at);

    @Query("""
            SELECT DISTINCT e.receipt FROM PlanEntry e
            WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId AND e.id.place = :place
                AND e.receipt IS NOT NULL AND e.tookBack = false
            ORDER BY e.receipt
            """)
    List<String> present(long workspaceId, long itemId, Place place);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            UPDATE PlanEntry e SET e.findingId = null
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.id.place = :place
                AND e.receipt = :receipt
            """)
    void forgetMessage(long workspaceId, long accountId, Place place, String receipt);

    @Query("""
            SELECT e FROM PlanEntry e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<PlanEntry> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry(
                new de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey(e.id.problemId, e.id.person, e.id.place),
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
