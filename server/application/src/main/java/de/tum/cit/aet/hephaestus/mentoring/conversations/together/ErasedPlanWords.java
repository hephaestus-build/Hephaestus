package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The places and the names of a problem are cut out of the statement of a Check, and a name can be a login. They go
 * with each Check that says something about the problem, also when another Check still sees it: the row does not tell
 * which statement they are from. The next review writes them again. The entries stay, so nobody is told twice.
 *
 * <p>The caller holds the locks of the Checks. The numbers of the items come after them, in the order of the items.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ErasedPlanWords {
    private final ItemNumberRepository numbers;
    private final FeedbackDeliveryProblemRepository problems;
    private final OwnerScope owners;

    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long workspaceId, Collection<Long> itemIds) {
        owners.keepWorkspaceJob(workspaceId);
        numbers.lockInIdOrder(workspaceId, itemIds.toArray(Long[]::new));
    }

    /** In the transaction that erases the Checks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(long workspaceId, Collection<Long> itemIds, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return;
        owners.inWorkspaceJob(workspaceId, () -> clear(workspaceId, itemIds, problemIds));
    }

    /**
     * In a transaction of its own, for the erasure of a person: its transaction is bound to the account and cannot open
     * a plan. Call it before that transaction locks something that comes after the number of an item. If the erasure
     * fails afterwards, its next pass finds the words gone.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void forgetFirst(long workspaceId, Collection<Long> itemIds, Collection<UUID> problemIds) {
        owners.ofWorkspaceJob(workspaceId);
        clear(workspaceId, itemIds, problemIds);
    }

    private void clear(long workspaceId, Collection<Long> itemIds, Collection<UUID> problemIds) {
        var planned = numbers.lockInIdOrder(workspaceId, itemIds.toArray(Long[]::new));
        if (planned.isEmpty()) return;
        problems.forgetWords(workspaceId, planned.toArray(Long[]::new), problemIds.toArray(UUID[]::new));
    }
}
