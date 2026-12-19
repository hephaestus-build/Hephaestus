package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamResults;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TeamResultService implements TeamResults {
    private final TeamResultRepository links;

    @Override
    public void link(long workspaceId, UUID teamId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return;
        links.link(workspaceId, teamId, resultIds);
    }
}
