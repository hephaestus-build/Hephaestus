package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.List;

/**
 * Work supplies item keys for personal export and erasure. Reviews uses them to find copies.
 * This gives no access decision or item content.
 */
public interface SourceItems {
    /**
     * All workspaces, including removed items. Each issue or pull request, thread and document matches only
     * its own source ids. Include its immediate children. An item that is also a source appears once, as direct.
     */
    List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents);

    /** Imported items of the document mirrors in a person's scope, including removed work. */
    interface DocumentImports {
        List<Long> itemIds(Collection<Long> documentIds);
    }

    /** Direct workspace items of a person's threads, including removed work. */
    interface ThreadImports {
        List<Match> items(Collection<Long> threadIds);
    }

    record Match(long workspaceId, long itemId, boolean direct) {}
}
