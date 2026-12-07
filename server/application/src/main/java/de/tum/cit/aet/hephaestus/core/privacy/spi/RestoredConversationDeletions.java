package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.List;
import java.util.UUID;

/**
 * Deletes again, after a database restore, the legacy conversation rows that a {@link
 * PrivacyJournalKind#CONVERSATION_ENTRIES_DELETED} fact lists.
 */
public interface RestoredConversationDeletions {

    /**
     * Redacts the listed entries and their copies, clears the listed residues, and empties a listed conversation
     * when every entry in its restored tree is listed. It deletes the conversation only when empty. An absent id
     * is skipped, so a second call changes nothing.
     */
    void deleteAgain(long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds);
}
