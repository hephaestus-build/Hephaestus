package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Keep the grant alongside the displayed facet. Public source keys do not contain a connection id. */
record ActivityFilters(long workspaceId, List<Repository> repositories, List<ActivityTeamDTO> teams) {
    record Repository(
            ActivityScope.Import grant, String selector, boolean ambiguousPath, ActivityRepositoryDTO facet) {}

    ActivityFacetsDTO facets() {
        return new ActivityFacetsDTO(
                repositories.stream().map(Repository::facet).distinct().toList(), teams);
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
        return scope(Set.of(), repositories);
    }

    private ActivityScope scope(Set<Long> teamIds, List<Repository> selected) {
        return new ActivityScope(
                workspaceId,
                Set.of(),
                teamIds,
                selected.stream().map(Repository::grant).collect(Collectors.toUnmodifiableSet()));
    }

    ActivityScope publicDetail(Set<String> keys) {
        if (keys.isEmpty()
                && repositories.stream()
                                .map(Repository::selector)
                                .distinct()
                                .limit(2)
                                .count()
                        > 1) {
            throw new EntityNotFoundException("Repository", "source");
        }
        return select(null, keys);
    }

    ActivityScope select(@Nullable String team, Set<String> keys) {
        var paths = new HashSet<>(keys);
        var sources = paths.stream().filter(key -> key.startsWith("source:")).toList();
        if (sources.size() > 1) throw new EntityNotFoundException("Repository", String.join(",", sources));
        paths.removeAll(sources);
        var matches = repositories.stream()
                .filter(row -> sources.isEmpty() || sources.contains(row.selector()))
                .filter(row -> paths.isEmpty() || paths.contains(row.facet().key()))
                .toList();
        if (matches.isEmpty() && !keys.isEmpty())
            throw new EntityNotFoundException("Repository", String.join(",", keys));
        if (sources.isEmpty() && !paths.isEmpty() && matches.stream().anyMatch(Repository::ambiguousPath)) {
            throw new EntityNotFoundException("Repository", String.join(",", paths));
        }
        var connections = matches.stream()
                .map(row -> row.grant().connectionId())
                .distinct()
                .toList();
        if (connections.size() > 1) {
            if (!sources.isEmpty() || !paths.isEmpty() || team != null)
                throw new EntityNotFoundException("Repository", String.join(",", keys));
            // Only the initial view can choose a default. An explicit source must identify one import.
            var first = matches.stream()
                    .min(Comparator.comparing(Repository::selector)
                            .thenComparingLong(row -> row.grant().connectionId()))
                    .orElseThrow();
            matches = matches.stream()
                    .filter(row -> row.grant().connectionId() == first.grant().connectionId())
                    .toList();
        }
        if (!paths.isEmpty()
                && (matches.size() != paths.size()
                        || matches.stream()
                                        .map(row -> row.facet().key())
                                        .distinct()
                                        .count()
                                != paths.size())) {
            throw new EntityNotFoundException("Repository", String.join(",", paths));
        }
        if (team == null) return scope(Set.of(), matches);
        var selected = matches.isEmpty()
                ? teams
                : teams.stream()
                        .filter(candidate -> candidate.reference() instanceof ProviderReference.Visible visible
                                && visible.origin().sourceKey().equals(Long.toString(connections.getFirst())))
                        .toList();
        return scope(descendants(team, selected), matches);
    }

    static String selector(ActivityTeamDTO team) {
        if (!(team.reference() instanceof ProviderReference.Visible visible))
            throw new EntityNotFoundException("Team", team.key());
        return visible.noun().one() + ":" + team.id();
    }

    Set<Long> descendants(String team) {
        return descendants(team, teams);
    }

    private static Set<Long> descendants(String team, List<ActivityTeamDTO> selected) {
        var roots = selected.stream()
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
                selected.stream()
                        .filter(candidate -> next.equals(candidate.parentId()))
                        .map(ActivityTeamDTO::id)
                        .forEach(pending::add);
            }
        }
        return Set.copyOf(teamIds);
    }
}
