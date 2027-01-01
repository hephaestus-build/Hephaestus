package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.Checks;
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
class CheckHoldQuery implements Checks {

    private final SubmittedVersions versions;
    private final CheckRepository checks;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Held> hold(long workspaceId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return Map.of();
        var locked = checks.shareInIdOrder(workspaceId, checkIds.toArray(UUID[]::new));
        return states(workspaceId, checkIds, locked);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Held> holdForBoard(
            long workspaceId, Collection<UUID> versionIds, Collection<UUID> checkIds, Collection<UUID> problemIds) {
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation != null && isolation != TransactionDefinition.ISOLATION_READ_COMMITTED) {
            throw new IllegalStateException("A hold on board checks requires READ COMMITTED");
        }
        versions.holdAll(workspaceId, versionIds);
        if (checkIds.isEmpty() && problemIds.isEmpty()) return Map.of();
        var locked = checks.shareWithProblemsInIdOrder(
                workspaceId, checkIds.toArray(UUID[]::new), problemIds.toArray(UUID[]::new));
        return states(workspaceId, checkIds, locked);
    }

    /**
     * A lock that waited sees the new check row but not its marks. Read again in a separate statement, and only
     * for the rows that the first statement locked.
     */
    private Map<UUID, Held> states(long workspaceId, Collection<UUID> requested, Collection<UUID> locked) {
        var held = new HashMap<UUID, Held>();
        for (var id : requested) held.put(id, new Held.Deleted());
        if (!locked.isEmpty()) {
            for (var state : checks.heldStates(workspaceId, locked.toArray(UUID[]::new))) {
                held.put(state.getId(), held(state));
            }
        }
        return held;
    }

    private static Held held(CheckRepository.HeldState state) {
        if (state.getMarkedIncorrect()) return new Held.MarkedIncorrect();
        if (state.getEmptied()) return new Held.Emptied();
        // A check whose work is gone is deleted with it, and whether the work changed is a read of the work.
        return state.getReplaced() ? new Held.Lapsed(NoLongerHolds.NEWER_CHECK) : new Held.Stands();
    }
}
