package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.util.List;
import java.util.Optional;

public interface WorkspaceMemberships {
    Optional<WorkspaceRole> activeRole(long workspaceId, long accountId);

    /** The accounts with a current membership in the workspace, hidden members included. */
    List<Long> currentAccountIds(long workspaceId);

    long accountIdForUser(long scmUserId);

    /** The workspaces where the account has a membership row, also one it left, and its personal space. */
    List<Long> workspaceIds(long accountId);

    /** Whether the account is or was a member of the workspace. A contributor who only was hidden never was one. */
    boolean hasMembership(long workspaceId, long accountId);

    /** The caller holds its capture and account-write fences before this command takes the workspace row lock. */
    void setContributorHidden(long workspaceId, long accountId, boolean hidden);

    /**
     * Whether the workspace's members come from a provider roster sync: an organization or group account with a GitHub
     * or GitLab connection that is not disconnected. The sync departs every member whom the roster lacks, so a person
     * who joins by their own act would leave again at the next sync.
     */
    boolean membersFollowProviderRoster(long workspaceId);

    /**
     * Makes the account, which has no current membership, a current {@code MEMBER} of the workspace by its own act
     * through a team project join link, with a role that a person decided. A membership that ended comes back; nothing
     * else of it comes back. It records a created role, and share-locks the membership until the caller's transaction
     * ends.
     *
     * <p>The caller holds the workspace share-locked ({@link WorkspaceLocks#holdActive}), which every other membership
     * change locks for update, and the account's record-write fence.
     *
     * @return whether this call made the membership; false when a join beside it made it first
     */
    boolean joinByLink(long workspaceId, long accountId);
}
