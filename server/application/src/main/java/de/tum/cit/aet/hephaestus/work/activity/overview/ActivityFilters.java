package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Keep the grant alongside the displayed facet. */
record ActivityFilters(long workspaceId, List<Repository> repositories, List<ActivityTeamDTO> teams) {
    record Repository(ActivityScope.Import grant, String selector, ActivityRepositoryDTO facet) {}

    List<ActivityRepositoryDTO> offered() {
        return repositories.stream().map(Repository::facet).distinct().toList();
    }

    List<ActivityFilters> bySource() {
        return repositories.stream()
                .collect(Collectors.groupingBy(Repository::selector, LinkedHashMap::new, Collectors.toList()))
                .entrySet()
                .stream()
                .map(entry -> new ActivityFilters(
                        workspaceId,
                        entry.getValue(),
                        teams.stream()
                                .filter(team -> team.reference() instanceof ProviderReference.Visible visible
                                        && entry.getKey()
                                                .equals("source:"
                                                        + visible.origin().sourceKey()))
                                .toList()))
                .toList();
    }

    ProviderReference tool() {
        var reference =
                (ProviderReference.Visible) repositories.getFirst().facet().reference();
        return reference.origin().tool(null, false);
    }

    ActivityScope all() {
        return new ActivityScope(
                workspaceId,
                Set.of(),
                Set.of(),
                repositories.stream().map(Repository::grant).collect(Collectors.toUnmodifiableSet()));
    }

    static String selector(ActivityTeamDTO team) {
        if (!(team.reference() instanceof ProviderReference.Visible visible))
            throw new EntityNotFoundException("Team", team.key());
        return visible.noun().one() + ":" + team.id();
    }

    Set<Long> descendants(String team) {
        var roots = teams.stream()
                .filter(candidate -> (candidate.key().equals(team)
                        || selector(candidate).equals(team)
                        || (candidate.reference() instanceof ProviderReference.Visible visible
                                && team.equals(visible.path()))))
                .toList();
        if (roots.size() != 1) throw new EntityNotFoundException("Team", team);
        var teamIds = new HashSet<Long>();
        var pending = new ArrayDeque<Long>(List.of(roots.getFirst().id()));
        while (!pending.isEmpty()) {
            Long next = pending.pop();
            if (teamIds.add(next)) {
                teams.stream()
                        .filter(candidate -> next.equals(candidate.parentId()))
                        .map(ActivityTeamDTO::id)
                        .forEach(pending::add);
            }
        }
        return Set.copyOf(teamIds);
    }
}
