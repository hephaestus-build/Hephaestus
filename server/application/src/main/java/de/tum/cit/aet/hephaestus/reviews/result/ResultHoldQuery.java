package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultHoldQuery implements ResultHolds, Results {

    private final ResultRepository results;
    private final SubmittedVersions versions;

    /**
     * Two statements: a lock that waited reads the locked row again, but not the marks of that row, so only a statement
     * that starts after the lock sees both.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Held> hold(long workspaceId, Collection<UUID> resultIds) {
        var held = new HashMap<UUID, Held>();
        if (resultIds.isEmpty()) return held;
        var ids = resultIds.toArray(UUID[]::new);
        results.shareInIdOrder(workspaceId, ids);
        for (var id : resultIds) held.put(id, new Held.Deleted());
        for (var state : results.heldStates(workspaceId, ids)) held.put(state.getId(), held(state));
        return held;
    }

    private static Held held(ResultRepository.HeldState state) {
        if (state.getMarkedIncorrect()) return new Held.MarkedIncorrect();
        if (state.getEmptied()) return new Held.Emptied();
        var ended = state.getEndReason();
        return ended == null ? new Held.Stands() : new Held.Ended(ResultEndReason.valueOf(ended));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdInIdOrder(long workspaceId, UUID teamId, Collection<UUID> resultIds, Collection<UUID> problemIds) {
        holdResults(workspaceId, teamId, resultIds, problemIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdWithVersions(
            long workspaceId,
            UUID teamId,
            Collection<UUID> versionIds,
            Collection<UUID> resultIds,
            Collection<UUID> problemIds) {
        versions.holdAll(workspaceId, teamId, versionIds);
        holdResults(workspaceId, teamId, resultIds, problemIds);
    }

    private void holdResults(long workspaceId, UUID teamId, Collection<UUID> resultIds, Collection<UUID> problemIds) {
        if (resultIds.isEmpty() && problemIds.isEmpty()) return;
        results.shareOfTeamInIdOrder(
                workspaceId, teamId, resultIds.toArray(UUID[]::new), problemIds.toArray(UUID[]::new));
    }
}
