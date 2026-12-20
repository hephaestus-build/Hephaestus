package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;

/**
 * Deletes again, after a database restore, a developer's conversation message, or a team member's question that its
 * author took back, that the erasure recovery manifest lists.
 */
public interface RestoredMessageDeletions {

    /**
     * Erases the message's words and every copy of them, as the developer's delete or the member's withdrawal did.
     *
     * @return whether it erased: false when the restore has no such message in the workspace or it is erased already
     */
    boolean deleteAgain(long workspaceId, UUID entryId);

    /** Erases a Slack question and its copies only when the backup holds words from before the edit. */
    void eraseBeforeRevision(long workspaceId, UUID entryId, long beforeRevision);
}
