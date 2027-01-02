package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.util.Set;

public interface MemberReviewScope {
    /** The caller supplies selectable members. This applies only the workspace's people scope to them. */
    Set<Long> admittedAccountIds(long workspaceId, Set<Long> accountIds);
}
