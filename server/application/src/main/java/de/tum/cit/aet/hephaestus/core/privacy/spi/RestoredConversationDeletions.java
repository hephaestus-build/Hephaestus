package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.List;
import java.util.UUID;

/**
 * Deletes again, after a database restore, the legacy conversation rows that a {@link
 * PrivacyJournalKind#CONVERSATION_ENTRIES_DELETED} fact lists.
 */
public interface RestoredConversationDeletions {

    /**
     * Deletes the listed entries of the workspace that the restore brought back, with every copy of them but no reader,
     * clears the listed residues to rows without words, and deletes each listed conversation that is empty. An absent
     * id is skipped, so a second call changes nothing.
     */
    void deleteAgain(long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds);
}
