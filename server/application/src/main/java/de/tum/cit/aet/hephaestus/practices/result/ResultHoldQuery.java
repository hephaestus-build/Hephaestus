package de.tum.cit.aet.hephaestus.practices.result;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ResultHolds;
import java.util.Collection;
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdInIdOrder(
            long workspaceId, UUID teamId, Collection<UUID> resultIds, Collection<UUID> problemIds) {
        if (resultIds.isEmpty() && problemIds.isEmpty()) return;
        results.shareOfTeamInIdOrder(
                workspaceId, teamId, resultIds.toArray(UUID[]::new), problemIds.toArray(UUID[]::new));
    }
}
