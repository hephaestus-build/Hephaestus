package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository.StandingItemRow;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository.TeamSubmission;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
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
    private final ItemIndexService itemIndex;
    private final CapturedVersionFacts captures;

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
        var kinds = new HashMap<Long, String>();
        items.findStandingItemKinds(workspaceId, teamItemIds).forEach(row -> kinds.put(row.itemId(), row.kind()));
        captures.ofWorks(workspaceId, teamItemIds).forEach(fact -> kinds.put(fact.workId(), fact.kind()));
        return Map.copyOf(kinds);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Instant> newestSubmissions(long workspaceId, Collection<UUID> teamIds) {
        if (teamIds.isEmpty()) return Map.of();
        return items.findNewestSubmissions(workspaceId, teamIds).stream()
                .collect(Collectors.toMap(TeamSubmission::getTeamId, TeamSubmission::getSubmittedAt));
    }

    @Override
    @Transactional(readOnly = true)
    public List<StandingItem> newestStandingItems(long workspaceId, Collection<UUID> teamIds, int perTeam) {
        if (teamIds.isEmpty()) return List.of();
        var rows = items.findNewestStandingItems(workspaceId, teamIds, perTeam);
        var indexed = itemIndex.idsOfSources(
                workspaceId,
                rows.stream().map(TeamItemsAdapter::source).distinct().toList());
        // A submission indexes its item in the transaction that stores it. An item without an index row is left out:
        // no trial or review can name it.
        return rows.stream()
                .flatMap(row -> Optional.ofNullable(indexed.get(source(row))).stream()
                        .map(itemId -> new StandingItem(row.teamId(), itemId, row.kind())))
                .toList();
    }

    private static ItemIndexService.Source source(StandingItemRow row) {
        return new ItemIndexService.Source(row.kind(), row.teamItemId());
    }
}
