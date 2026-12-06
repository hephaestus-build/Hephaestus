package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * Deletes again, after a database restore, the mentor rows that a {@link
 * PrivacyJournalKind#CONVERSATION_ENTRIES_DELETED} fact lists. The fact names no person, so recovery asks for each
 * account, and the owning adapter acts under that account's own row policy.
 */
public interface RestoredMentorDeletions {

    /**
     * Deletes the listed messages and places of the account that the restore brought back, keeps each listed source as a
     * tombstone, and stops each listed request, so nothing more is sent for it. An absent id is skipped.
     */
    void deleteAgain(long accountId, ConversationEntriesDeleted deletion);
}
