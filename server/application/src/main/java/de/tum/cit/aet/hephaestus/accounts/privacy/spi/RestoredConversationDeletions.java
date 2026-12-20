package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Deletes again, after a database restore, a developer's whole conversation in a workspace that the erasure recovery
 * manifest lists.
 */
public interface RestoredConversationDeletions {

    /**
     * Does the developer's delete again: erases the entries {@code entryIds} that it erased, with every copy of them,
     * and hides the conversation up to {@code through}. Without ids, erases every entry of the developer's conversation
     * created at or before {@code through}.
     *
     * @return whether it changed anything: false when the restore has nothing of it or it is deleted already
     */
    boolean deleteAgain(long workspaceId, long accountId, Instant through, @Nullable List<UUID> entryIds);
}
