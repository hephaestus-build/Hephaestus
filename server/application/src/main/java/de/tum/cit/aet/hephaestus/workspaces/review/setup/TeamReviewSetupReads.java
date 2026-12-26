package de.tum.cit.aet.hephaestus.workspaces.review.setup;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetups;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewSetupReads implements TeamReviewSetups {

    private final ReviewSetupRepository setups;
    private final TeamReviewSetupPractices practices;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Offered> standingOf(long workspaceId, Collection<UUID> teamIds) {
        if (teamIds.isEmpty()) return Map.of();
        record Setup(UUID id, Set<Long> practiceIds) {}
        var rows = setups.findStandingPracticesOfTeams(workspaceId, teamIds);
        // By slug, and only those in use: a setup that names no other practice is left out.
        var slugs = practices.slugsInUse(
                workspaceId,
                rows.stream()
                        .map(ReviewSetupRepository.StandingPractice::practiceId)
                        .collect(Collectors.toSet()));
        var byTeam = new LinkedHashMap<UUID, Setup>();
        for (var row : rows) {
            if (!slugs.containsKey(row.practiceId())) continue;
            // An offer leaves at most one standing setup. Rows come by setup age, so the newest wins if there were two.
            var setup = byTeam.get(row.teamId());
            if (setup == null || !setup.id().equals(row.setupId())) {
                setup = new Setup(row.setupId(), new HashSet<>());
                byTeam.put(row.teamId(), setup);
            }
            setup.practiceIds().add(row.practiceId());
        }
        var offered = new LinkedHashMap<UUID, Offered>();
        byTeam.forEach((team, setup) -> offered.put(
                team,
                new Offered(
                        setup.id(),
                        slugs.entrySet().stream()
                                .filter(practice -> setup.practiceIds().contains(practice.getKey()))
                                .map(Map.Entry::getValue)
                                .toList())));
        return offered;
    }
}
