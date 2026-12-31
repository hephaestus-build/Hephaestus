package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The free words that sessions leave on the feedback plans: the advice of a Mentor and the reason of a point. They can
 * repeat a source that ended, and no row says which source they rest on.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionWords {
    private final PlanLock locks;
    private final PlanAdviceRepository advice;
    private final PlanEntryRepository entries;
    private final TransactionTemplate transactions;

    /** Removes these words from each plan of the workspace. The plan keeps its points, their state and the kind of reason. */
    public void forget(long workspaceId) {
        var items = Objects.requireNonNull(transactions.execute(status -> {
            locks.bind(workspaceId);
            var found = new TreeSet<>(advice.itemsWithWords(workspaceId));
            found.addAll(entries.itemsWithReason(workspaceId));
            return found;
        }));
        for (long item : items)
            transactions.executeWithoutResult(status -> {
                var step = locks.lock(workspaceId, item);
                advice.of(workspaceId, item).forEach(PlanAdvice::forgetWords);
                step.entries.values().forEach(PlanEntry::forgetReason);
            });
    }
}
