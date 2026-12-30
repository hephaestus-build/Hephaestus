package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultHoldQuery implements Results {

    private final SubmittedVersions versions;
    private final ResultRepository results;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Held> hold(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        var locked = results.shareInIdOrder(workspaceId, resultIds.toArray(UUID[]::new));
        return states(workspaceId, resultIds, locked);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Held> holdForBoard(
            long workspaceId, Collection<UUID> versionIds, Collection<UUID> resultIds, Collection<UUID> problemIds) {
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation != null && isolation != TransactionDefinition.ISOLATION_READ_COMMITTED) {
            throw new IllegalStateException("A hold on board results requires READ COMMITTED");
        }
        versions.holdAll(workspaceId, versionIds);
        if (resultIds.isEmpty() && problemIds.isEmpty()) return Map.of();
        var locked = results.shareWithProblemsInIdOrder(
                workspaceId, resultIds.toArray(UUID[]::new), problemIds.toArray(UUID[]::new));
        return states(workspaceId, resultIds, locked);
    }

    /**
     * A lock that waited sees the new result row but not its marks. Read again in a separate statement, and only
     * for the rows that the first statement locked.
     */
    private Map<UUID, Held> states(long workspaceId, Collection<UUID> requested, Collection<UUID> locked) {
        var held = new HashMap<UUID, Held>();
        for (var id : requested) held.put(id, new Held.Deleted());
        if (!locked.isEmpty()) {
            for (var state : results.heldStates(workspaceId, locked.toArray(UUID[]::new))) {
                held.put(state.getId(), held(state));
            }
        }
        return held;
    }

    private static Held held(ResultRepository.HeldState state) {
        if (state.getMarkedIncorrect()) return new Held.MarkedIncorrect();
        if (state.getEmptied()) return new Held.Emptied();
        // A result whose work is gone is deleted with it, and whether the work changed is a read of the work.
        return state.getReplaced() ? new Held.Lapsed(NoLongerHolds.NEWER_RESULT) : new Held.Stands();
    }
}
