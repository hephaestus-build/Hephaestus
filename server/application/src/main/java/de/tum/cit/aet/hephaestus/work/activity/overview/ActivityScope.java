package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import java.util.Set;
import java.util.stream.Collectors;

/** The monitor identifies the exact import. Several connections can read the same repository. */
public record ActivityScope(
        long workspaceId,
        Set<Long> actorIds,
        Set<Long> teamIds,
        Set<Import> imports,
        boolean publicOnly,
        WithoutAccount withoutAccount) {

    public record Import(long monitorId, long connectionId, long providerId, long repositoryId) {}

    /** Which contributors without an account that chose to show a public read includes. A member read includes all. */
    public enum WithoutAccount {
        SHOWN,
        HIDDEN,
        /** Only them, to count those that a public page does not name. */
        ONLY
    }

    public ActivityScope(long workspaceId, Set<Long> actorIds, Set<Long> teamIds, Set<Import> imports) {
        this(workspaceId, actorIds, teamIds, imports, false, WithoutAccount.SHOWN);
    }

    ActivityScope published(WithoutAccount visibility) {
        return new ActivityScope(workspaceId, actorIds, teamIds, imports, true, visibility);
    }

    ActivityScope of(Set<Long> actors) {
        var included = actorIds.isEmpty()
                ? actors
                : actors.stream().filter(actorIds::contains).collect(Collectors.toUnmodifiableSet());
        return new ActivityScope(workspaceId, included, teamIds, imports, publicOnly, withoutAccount);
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
        return (publicOnly ? ActivityKind.publicStoredEventTypes() : ActivityKind.storedEventTypes())
                .toArray(String[]::new);
    }

    boolean inTeams() {
        return !teamIds.isEmpty();
    }
}
