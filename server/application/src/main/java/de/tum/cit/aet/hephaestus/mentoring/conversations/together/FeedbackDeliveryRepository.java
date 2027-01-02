package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.LockModeType;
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
interface FeedbackDeliveryRepository extends Repository<FeedbackDelivery, FeedbackDelivery.Id> {
    @Transactional
    FeedbackDelivery save(FeedbackDelivery entry);

    /**
     * What the person was told and may still read. A withdrawn Finding is not shown again. Until its correction is sent,
     * neither is another point of the same text.
     */
    @Query("""
            SELECT e FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.state = :said
                AND e.receipt IS NOT NULL AND e.tookBack = false
                AND NOT EXISTS (
                    SELECT 1 FROM FeedbackDelivery w, FeedbackDeliveryProblem p
                    WHERE w.workspaceId = e.workspaceId AND w.id.itemId = e.id.itemId AND w.receipt = e.receipt
                        AND p.workspaceId = w.workspaceId AND p.id.itemId = w.id.itemId
                        AND p.id.problemId = w.id.problemId AND p.state = :withdrawn
                        AND (w.owes = true OR w.id.problemId = e.id.problemId))
            ORDER BY e.id.itemId, e.id.problemId
            """)
    List<FeedbackDelivery> delivered(long workspaceId, long accountId, Entry.State said, Problem.State withdrawn);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT e FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.id.place = :place
                AND e.receipt = :receipt
            ORDER BY e.id.itemId, e.id.problemId
            """)
    List<FeedbackDelivery> holdReceipt(long workspaceId, long accountId, Place place, String receipt);

    @Query("""
            SELECT DISTINCT e.receipt FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId AND e.id.place = :place
                AND e.receipt IS NOT NULL AND e.tookBack = false
            ORDER BY e.receipt
            """)
    List<String> present(long workspaceId, long itemId, Place place);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            UPDATE FeedbackDelivery e SET e.findingVersionId = null
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.id.place = :place
                AND e.receipt = :receipt
            """)
    void forgetMessage(long workspaceId, long accountId, Place place, String receipt);

    @Query("""
            SELECT e FROM FeedbackDelivery e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<FeedbackDelivery> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry(
                new de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey(e.id.problemId, e.id.person, e.id.place),
                e.state, e.held, e.receipt, e.owes, e.tookBack, e.unsure, e.elsewhere, e.reason, e.because)
            FROM FeedbackDelivery e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            ORDER BY e.id.problemId, e.id.person, e.id.place
            """)
    List<Entry> read(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The people whom the plan of the item still has something to tell in this place. */
    @Query("""
            SELECT DISTINCT e.accountId FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId AND e.id.place = :place
                AND e.accountId IS NOT NULL AND (e.state IN :states OR e.owes = true)
            """)
    List<Long> addressed(long workspaceId, long itemId, Place place, Collection<Entry.State> states);

    /** The items with an entry for a person in one of these states, in the order in which they are locked. */
    @Query("""
            SELECT DISTINCT e.id.itemId FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.accountId = :accountId AND e.state IN :states
            ORDER BY e.id.itemId
            """)
    List<Long> itemsOf(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("states") Collection<Entry.State> states);

    @Query("""
            SELECT DISTINCT e.id.itemId FROM FeedbackDelivery e
            WHERE e.workspaceId = :workspaceId AND e.reason IS NOT NULL
            """)
    List<Long> itemsWithReason(@Param("workspaceId") long workspaceId);
}
