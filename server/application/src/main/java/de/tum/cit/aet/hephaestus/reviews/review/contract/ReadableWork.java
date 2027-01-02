package de.tum.cit.aet.hephaestus.reviews.review.contract;

import java.util.Set;

/** Whether a member may read reviewed work now, as far as the stored access of its tool proves it. */
public interface ReadableWork {
    /**
     * Those of {@code itemIds} that the account may read. Removed work, and work of a repository without a proof of
     * access, is left out. Work that no repository holds has no stored access, so it is always included. The caller
     * has checked the membership. It can hold a transaction: no tool is asked.
     */
    Set<Long> readableBy(long workspaceId, long accountId, Set<Long> itemIds);
}
