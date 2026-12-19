package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;

public interface MembershipPageQuery {
    /**
     * Every current member whose account is not deleted, including those whose erasure runs or failed, unpaged. Only
     * redaction reads it, and it checks every current member's name, however large the workspace.
     */
    List<Long> accountIdsToRedact(long workspaceId);

    boolean isCurrentMember(long workspaceId, long accountId);
}
