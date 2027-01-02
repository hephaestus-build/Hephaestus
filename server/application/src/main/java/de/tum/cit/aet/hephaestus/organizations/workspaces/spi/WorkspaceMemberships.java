package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WorkspaceMemberships {
    Optional<WorkspaceRole> activeRole(long workspaceId, long accountId);

    /** The accounts with a current membership in the workspace, hidden members included. */
    List<Long> currentAccountIds(long workspaceId);

    /** The requested accounts that joined this workspace, including former members. */
    List<Long> accountIdsEverJoined(long workspaceId, Collection<Long> ids);

    long accountIdForUser(long scmUserId);

    /** The workspaces where the account has a membership row, also one it left, and its personal space. */
    List<Long> workspaceIds(long accountId);

    /** Whether the account is or was a member of the workspace. A contributor who only was hidden never was one. */
    boolean hasMembership(long workspaceId, long accountId);

    /** The caller holds its capture and account-write fences before this command takes the workspace row lock. */
    void setContributorHidden(long workspaceId, long accountId, boolean hidden);
}
