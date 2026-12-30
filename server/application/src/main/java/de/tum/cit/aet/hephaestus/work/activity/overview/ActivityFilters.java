package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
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
        var roots = selected.stream()
                .filter(candidate -> candidate.key().equals(team))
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
        return scope(Set.copyOf(teamIds), matches);
    }
}
