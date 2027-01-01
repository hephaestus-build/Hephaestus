package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.util.List;

public interface MembershipPageQuery {
    /**
     * Every current member whose account is not deleted, including those whose erasure runs or failed, unpaged. Only
     * redaction reads it, and it checks every current member's name, however large the workspace.
     */
    List<Long> accountIdsToRedact(long workspaceId);

    boolean isCurrentMember(long workspaceId, long accountId);

    /**
     * Every account that is or was a member of the workspace, in the transaction of the caller. A contributor who only
     * was hidden never was one. It gives the answer of {@link WorkspaceMemberships#hasMembership} for all accounts at once.
     */
    List<Long> accountIdsEverJoined(long workspaceId);
}
