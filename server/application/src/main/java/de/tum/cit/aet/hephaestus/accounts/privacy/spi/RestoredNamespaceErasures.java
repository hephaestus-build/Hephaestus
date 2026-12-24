package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;

/** Erases again, after a database restore, a personal workspace's provider namespace that the manifest lists. */
public interface RestoredNamespaceErasures {

    /**
     * Erases the namespace and the login on these connections, and leaves what is erased already. It changes nothing when
     * the restore has no such workspace. A workspace that is not purged keeps its namespace until its purge.
     */
    void eraseAgain(long workspaceId, List<Long> connectionIds);
}
