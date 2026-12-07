package de.tum.cit.aet.hephaestus.workspace.spi;

import java.util.List;

public interface MembershipPageQuery {
    /**
     * Every current member whose account is not deleted, unpaged, including those whose erasure runs or failed. Only
     * redaction reads it: it must remove every member's name, however large the workspace. A paged read would leave out
     * the members past its last page.
     */
    List<Long> accountIdsToRedact(long workspaceId);

    boolean isCurrentMember(long workspaceId, long accountId);
}
