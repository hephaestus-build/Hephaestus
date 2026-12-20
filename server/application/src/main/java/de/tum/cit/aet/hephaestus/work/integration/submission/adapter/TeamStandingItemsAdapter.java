package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamStandingItems;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamStandingItemsAdapter implements TeamStandingItems {
    private final TeamItems items;

    @Override
    public List<StandingItem> newest(long workspaceId, Collection<UUID> teamIds, int perTeam) {
        return items.newestStandingItems(workspaceId, teamIds, perTeam).stream()
                .map(item -> new StandingItem(item.teamId(), item.itemId(), item.kind()))
                .toList();
    }

    @Override
    public Map<UUID, Instant> newestSubmissions(long workspaceId, Collection<UUID> teamIds) {
        return items.newestSubmissions(workspaceId, teamIds);
    }
}
