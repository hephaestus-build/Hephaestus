package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface MembershipReviewSelection {
    /**
     * The members whose work a review may read now. It depends on each person's AI choice, so only admission, results
     * and the person's own reads use it.
     */
    Set<Long> eligibleAccountIds(long workspaceId);

    Set<Long> eligibleAccountIds(long workspaceId, Collection<Long> accountIds);

    /**
     * The members that the people scope can hold. It does not depend on a person's AI choice, which is private (ADR
     * 0125): the members list, the scope counts and the answer to a scope change show this set.
     */
    Set<Long> selectableAccountIds(long workspaceId);

    Set<Long> selectableAccountIds(long workspaceId, Collection<Long> accountIds);

    /** The accounts of {@code accountIds} that the workspace's people scope admits. */
    Set<Long> peopleScopeAdmits(long workspaceId, Set<Long> accountIds);

    List<Long> selectedAccountIds(long workspaceId);

    void replaceSelection(long workspaceId, Collection<Long> accountIds);
}
