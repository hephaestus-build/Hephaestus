package de.tum.cit.aet.hephaestus.practices.result;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.spi.ResultHolds;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultHoldQuery implements ResultHolds {

    private final ResultRepository results;
    private final SubmittedVersions versions;

    @Override
    public Set<UUID> stored(long workspaceId, Collection<UUID> resultIds) {
        return resultIds.isEmpty() ? Set.of() : Set.copyOf(results.findStoredIds(workspaceId, resultIds));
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
