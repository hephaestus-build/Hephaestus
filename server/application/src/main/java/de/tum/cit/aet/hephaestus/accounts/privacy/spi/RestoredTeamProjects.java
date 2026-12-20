package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;

/**
 * Removes again, after a database restore, the project teams and team memberships that the erasure recovery manifest
 * lists, and the team memberships of each person whom it lists as having left a workspace. The database withdraws the
 * submitted work of each removed team. A team or a member that the restore lacks, or that is removed already, changes
 * nothing.
 */
public interface RestoredTeamProjects {

    /** Removes the workspace's team. */
    void removeAgain(long workspaceId, UUID teamId);

    /** Takes the account out of the workspace's team. */
    void removeMemberAgain(long workspaceId, UUID teamId, long accountId);

    /** Takes the account out of every team of the workspace, as its departure did. */
    void removeDepartedAgain(long workspaceId, long accountId);

    /** Deletes every join link: staff may have revoked one after the restore point. Staff make new links. */
    void forgetJoinLinks();
}
