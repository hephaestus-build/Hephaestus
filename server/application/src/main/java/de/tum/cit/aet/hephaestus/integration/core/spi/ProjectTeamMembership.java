package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Set;
import java.util.UUID;

/**
 * Who a project team's work reaches (ADR 0165), for a module that does not depend on the one that owns teams. A reader
 * that finds no implementation refuses.
 */
public interface ProjectTeamMembership {
    /**
     * Whether the account is now a member of the team and of its workspace. A workspace role grants nothing: an owner or
     * an admin outside the team gets false. A team of another workspace, a removed team and an unknown id get false.
     * It does not read the account's status: a caller that needs an active account checks that.
     */
    boolean isCurrentMember(long workspaceId, UUID teamId, long accountId);

    /** Whether the team is a team of the workspace that is not removed. An unknown id gets false. */
    boolean isStandingTeam(long workspaceId, UUID teamId);

    /** The workspace's teams that are not removed, in one read: each one that {@link #isStandingTeam} accepts. */
    Set<UUID> standingTeams(long workspaceId);

    /**
     * The teams of which the account is now a member, in one read: each team that {@link #isCurrentMember} accepts for
     * it, by the same rules. So it names standing teams only, and none while the account is not in the workspace. It
     * does not read the account's status either.
     */
    Set<UUID> currentTeams(long workspaceId, long accountId);
}
