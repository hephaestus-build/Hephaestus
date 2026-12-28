package de.tum.cit.aet.hephaestus.work.activity.overview;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Whose activity to read: the actors, and the teams whose repository and label settings narrow it. No team
 * means the whole workspace.
 */
public record ActivityScope(
        long workspaceId,
        Set<Long> actorIds,
        Set<Long> teamIds,
        Set<Long> repositoryIds,
        @Nullable Long selectedTeamId,
        boolean publicOnly,
        WithoutAccount withoutAccount) {

    /** Which contributors without an account that chose to show a public read includes. A member read includes all. */
    public enum WithoutAccount {
        SHOWN,
        HIDDEN,
        /** Only them, to count those that a public page does not name. */
        ONLY
    }

    public ActivityScope(long workspaceId, Set<Long> actorIds, Set<Long> teamIds, Set<Long> repositoryIds) {
        this(workspaceId, actorIds, teamIds, repositoryIds, null, false, WithoutAccount.SHOWN);
    }

    public ActivityScope(long workspaceId, Set<Long> actorIds, Set<Long> teamIds) {
        this(workspaceId, actorIds, teamIds, Set.of());
    }

    static ActivityScope published(long workspaceId, Set<Long> repositoryIds, WithoutAccount withoutAccount) {
        return new ActivityScope(workspaceId, Set.of(), Set.of(), repositoryIds, null, true, withoutAccount);
    }

    ActivityScope of(Set<Long> actors) {
        return new ActivityScope(
                workspaceId, actors, teamIds, repositoryIds, selectedTeamId, publicOnly, withoutAccount);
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
