package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;

/**
 * Work supplies item keys for personal export and erasure. The AI stores use them to find copies until Reviews
 * takes over review jobs. This gives no access decision or item content.
 */
public interface SourceItems {
    /**
     * All workspaces, including removed items. Each issue or pull request, thread and document matches only
     * its own source ids. Include its immediate children. An item that is also a source appears once, as direct.
     */
    List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents);

    record Match(long workspaceId, long itemId, boolean direct) {}
}
