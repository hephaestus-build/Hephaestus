package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reasons on a feedback plan can
 * repeat a source that ended, and no row says which source they rest on.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionWords {
    private final PlanLock locks;
    private final FeedbackDeliveryRepository entries;
    private final TransactionTemplate transactions;

    /** Removes these words from each plan of the workspace. The plan keeps its points, their state and the kind of reason. */
    public void forget(long workspaceId) {
        var items = Objects.requireNonNull(transactions.execute(status -> {
            locks.bind(workspaceId);
            return new TreeSet<>(entries.itemsWithReason(workspaceId));
        }));
        for (long item : items)
            transactions.executeWithoutResult(status -> {
                var step = locks.lock(workspaceId, item);
                step.entries.values().forEach(FeedbackDelivery::forgetReason);
            });
    }
}
