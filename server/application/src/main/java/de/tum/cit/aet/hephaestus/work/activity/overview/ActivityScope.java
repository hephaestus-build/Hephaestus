package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.util.Set;
import java.util.stream.Collectors;

/** The monitor identifies the exact import. Several connections can read the same repository. */
public record ActivityScope(long workspaceId, Set<Long> actorIds, Set<Import> imports) {

    public record Import(
            long monitorId,
            long connectionId,
            long providerId,
            long repositoryId,
            Set<Feature> features,
            boolean publishesStandaloneComments) {
        public Import {
            features = Set.copyOf(features);
        }
    }

    public Set<Long> issueMonitors() {
        return monitors(Feature.ISSUES);
    }

    public Set<Long> changeMonitors() {
        return monitors(Feature.CHANGES);
    }

    public Set<Long> standaloneCommentMonitors() {
        return imports.stream()
                .filter(Import::publishesStandaloneComments)
                .map(Import::monitorId)
                .collect(Collectors.toSet());
    }

    private Set<Long> monitors(Feature feature) {
        return imports.stream()
                .filter(row -> row.features().contains(feature))
                .map(Import::monitorId)
                .collect(Collectors.toSet());
    }

    Set<Long> repositories(Feature feature) {
        return imports.stream()
                .filter(row -> row.features().contains(feature))
                .map(Import::repositoryId)
                .collect(Collectors.toSet());
    }

    ActivityScope of(Set<Long> actors) {
        var included = actorIds.isEmpty()
                ? actors
                : actors.stream().filter(actorIds::contains).collect(Collectors.toUnmodifiableSet());
        return new ActivityScope(workspaceId, included, imports);
    }

    /** Only the work of these people. Nobody means no work, not the work of everyone. */
    ActivityScope by(Set<Long> actors) {
        return new ActivityScope(workspaceId, actors, actors.isEmpty() ? Set.of() : imports);
    }

    ActivityScope in(Set<Long> repositories) {
        return new ActivityScope(
                workspaceId,
                actorIds,
                imports.stream()
                        .filter(row -> repositories.contains(row.repositoryId()))
                        .collect(Collectors.toUnmodifiableSet()));
    }

    public Set<Long> repositoryIds() {
        return imports.stream().map(Import::repositoryId).collect(Collectors.toSet());
    }

    public Set<Long> monitorIds() {
        return imports.stream().map(Import::monitorId).collect(Collectors.toSet());
    }

    /** Only chronological lists may select several connections. They resolve a page per work group. */
    ScmReferences.Page page(ScmReferences.Page page) {
        return imports.isEmpty() ? page : page.onConnection(source().connectionId());
    }

    Import source() {
        var first = imports.iterator().next();
        if (imports.stream().anyMatch(row -> row.connectionId() != first.connectionId())) {
            throw new IllegalStateException("Activity requires one source");
        }
        return first;
    }

    /** The kinds that the reader of this scope sees, as {@code activity_event} stores them. */
    public String[] storedEventTypes() {
        return ActivityKind.storedEventTypes().toArray(String[]::new);
    }
}
