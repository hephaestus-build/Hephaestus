package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Which project team a submitted team item belongs to, and its newest version (ADR 0165). The module that stores
 * submitted work implements it, so a reader does not depend on that module. A reader that finds no implementation
 * refuses.
 */
public interface TeamItems {
    /**
     * The team of the item. Empty for a removed item, an unknown id and an item of another workspace. A removal of a
     * team removes its items. The answer says nothing about who is in the team: {@link ProjectTeamMembership} answers
     * that.
     */
    Optional<UUID> teamOf(long workspaceId, long teamItemId);

    /**
     * The newest version of the item that can still be read. Empty for an item with none, a removed item, an unknown id
     * and an item of another workspace.
     */
    Optional<UUID> newestAvailableVersion(long workspaceId, long teamItemId);

    /**
     * The stored kinds of the items, with the same scope and removal checks as {@link #teamOf}. It also answers for the
     * work that a member captured, which takes its ids from the same sequence.
     */
    Map<Long, String> kindsOf(long workspaceId, Collection<Long> teamItemIds);

    /**
     * The most recently created standing items of each named team, at most {@code perTeam} for each, in one read: by
     * team, then by creation, newest first. A new version of an item does not move it. A removed item, an item of another workspace and an item of a team that is not named are left out.
     */
    List<StandingItem> newestStandingItems(long workspaceId, Collection<UUID> teamIds, int perTeam);

    /**
     * When each named team last submitted a version of one of its standing items, in any state. A team without such a
     * version is left out. The answer names no submitter.
     */
    Map<UUID, Instant> newestSubmissions(long workspaceId, Collection<UUID> teamIds);

    /**
     * A standing item of a team, with its stored kind. {@code itemId} is its id in the item index, which a review and a
     * trial name, not the team item's own id. An item that the index lacks is left out.
     */
    record StandingItem(UUID teamId, long itemId, String kind) {}
}
