package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ToolPlaces;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Keep the grant alongside the displayed facet. */
record ActivityFilters(long workspaceId, List<Repository> repositories, List<Team> teams) {
    record Repository(ActivityScope.Import grant, String selector, ActivityRepositoryDTO facet) {}

    record Team(ToolPlaces.Group place, ActivityTeamDTO facet) {}

    List<ActivityRepositoryDTO> offered() {
        return repositories.stream().map(Repository::facet).distinct().toList();
    }

    List<ActivityTeamDTO> offeredTeams() {
        return teams.stream().map(Team::facet).toList();
    }

    List<ActivityFilters> bySource() {
        return repositories.stream()
                .collect(Collectors.groupingBy(Repository::selector, LinkedHashMap::new, Collectors.toList()))
                .values()
                .stream()
                .map(source -> new ActivityFilters(
                        workspaceId,
                        source,
                        teams.stream()
                                .filter(team -> source.stream()
                                        .anyMatch(row -> row.grant().connectionId()
                                                == team.place().connectionId()))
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
                repositories.stream().map(Repository::grant).collect(Collectors.toUnmodifiableSet()));
    }

    /** What the chosen team did here. On another connection its people count through their linked accounts. */
    ActivityScope of(ActivityTeamAccess.@Nullable Chosen team) {
        if (team == null) return all();
        boolean here =
                teams.stream().anyMatch(row -> team.keys().contains(row.place().key()));
        return here
                ? all().in(team.within().repositories()).by(team.within().members())
                : all().by(team.within().users());
    }

    /** The place with this key, and every place inside it. */
    Set<String> withDescendants(String team) {
        var places = teams.stream().map(Team::place).toList();
        if (places.stream().noneMatch(place -> place.key().equals(team)))
            throw new EntityNotFoundException("Team", team);
        return ToolPlaces.Group.withDescendants(places, Set.of(team));
    }
}
