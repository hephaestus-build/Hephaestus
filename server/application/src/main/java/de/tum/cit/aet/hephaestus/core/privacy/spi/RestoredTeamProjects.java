package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.UUID;

/**
 * Removes again, after a database restore, the project teams and team memberships that the erasure recovery manifest
 * lists. The database withdraws the submitted work that each removal ends. A team or a member that the restore lacks, or
 * that is removed already, changes nothing.
 */
public interface RestoredTeamProjects {

    /** Removes the workspace's team. */
    void removeAgain(long workspaceId, UUID teamId);

    /** Takes the account out of the workspace's team. */
    void removeMemberAgain(long workspaceId, UUID teamId, long accountId);
}
