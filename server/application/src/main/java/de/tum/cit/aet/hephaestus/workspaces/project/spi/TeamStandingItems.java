package de.tum.cit.aet.hephaestus.workspaces.project.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The standing items of named teams, as an admin's list of team projects shows them (ADR 0165). The module that stores
 * submitted work implements it. It names no member, account, version or work text.
 */
public interface TeamStandingItems {
    /**
     * The most recently created standing items of each named team, at most {@code perTeam} for each, in one read: by
     * team, then by creation, newest first. A new version of an item does not move it. A removed item, an item of
     * another workspace and an item of a team that is not named are left out.
     */
    List<StandingItem> newest(long workspaceId, Collection<UUID> teamIds, int perTeam);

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
