package de.tum.cit.aet.hephaestus.workspaces.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetups;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewSetupReads implements TeamReviewSetups {

    private final ReviewSetupRepository setups;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Offered> standingOf(long workspaceId, Collection<UUID> teamIds) {
        if (teamIds.isEmpty()) return Map.of();
        record Setup(UUID id, List<String> slugs) {}
        var byTeam = new LinkedHashMap<UUID, Setup>();
        for (var row : setups.findStandingPracticesOfTeams(workspaceId, teamIds)) {
            // An offer leaves at most one standing setup. Rows come by setup age, so the newest wins if there were two.
            var setup = byTeam.get(row.teamId());
            if (setup == null || !setup.id().equals(row.setupId())) {
                setup = new Setup(row.setupId(), new ArrayList<>());
                byTeam.put(row.teamId(), setup);
            }
            setup.slugs().add(row.slug());
        }
        var offered = new LinkedHashMap<UUID, Offered>();
        byTeam.forEach((team, setup) -> offered.put(team, new Offered(setup.id(), List.copyOf(setup.slugs()))));
        return offered;
    }
}
