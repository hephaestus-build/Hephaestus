package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamItemsAdapter implements TeamItems {
    private final TeamItemVersionRepository items;

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> teamOf(long workspaceId, long teamItemId) {
        return items.findStandingItemTeam(workspaceId, teamItemId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> newestAvailableVersion(long workspaceId, long teamItemId) {
        return items.findNewestAvailable(workspaceId, teamItemId);
    }
}
