package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Instant;

/**
 * Deletes again, after a database restore, a developer's whole conversation in a workspace that the erasure recovery
 * manifest lists.
 */
public interface RestoredConversationDeletions {

    /**
     * Erases every entry of the developer's conversation in the workspace that was created at or before {@code through},
     * with every copy of it, as the developer's delete did, and hides the conversation up to then again. A later entry
     * stays.
     *
     * @return whether it changed anything: false when the restore has no such conversation or it is deleted already
     */
    boolean deleteAgain(long workspaceId, long accountId, Instant through);
}
