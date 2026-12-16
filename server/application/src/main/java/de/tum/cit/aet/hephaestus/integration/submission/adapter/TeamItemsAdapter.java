package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository.ItemKindRow;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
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

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> kindsOf(long workspaceId, Collection<Long> teamItemIds) {
        if (teamItemIds.isEmpty()) return Map.of();
        return items.findStandingItemKinds(workspaceId, teamItemIds).stream()
                .collect(Collectors.toMap(ItemKindRow::itemId, ItemKindRow::kind));
    }

    @Override
    @Transactional(readOnly = true)
    public List<StandingItem> newestStandingItems(long workspaceId, Collection<UUID> teamIds, int perTeam) {
        if (teamIds.isEmpty()) return List.of();
        return items.findNewestStandingItems(workspaceId, teamIds, perTeam);
    }
}
