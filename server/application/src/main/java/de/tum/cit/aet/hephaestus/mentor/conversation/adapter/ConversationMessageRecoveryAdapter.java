package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamQuestionWithdrawals;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erasure recovery deletes a restored message again as the developer's delete did, and empties again a question that a
 * team member took back: both are a person's own words, recorded as one kind of fact.
 */
@Component
@ConditionalOnServerRole
class ConversationMessageRecoveryAdapter implements RestoredMessageDeletions {
    private final ConversationEntryService entries;
    private final TeamQuestionWithdrawals questions;

    ConversationMessageRecoveryAdapter(ConversationEntryService entries, TeamQuestionWithdrawals questions) {
        this.entries = entries;
        this.questions = questions;
    }

    /** A listed entry that is not the developer's own message stops the recovery: the manifest names it wrongly. */
    @Override
    @Transactional
    public boolean deleteAgain(long workspaceId, UUID entryId) {
        var entry = entries.find(workspaceId, entryId);
        if (entry.isEmpty()) return questions.withdrawAgain(workspaceId, entryId);
        if (entry.get().isRedacted()) return false;
        entries.deleteMessage(workspaceId, entryId);
        return true;
    }

    @Override
    public void eraseBeforeRevision(long workspaceId, UUID entryId, long beforeRevision) {
        entries.eraseBeforeRevision(workspaceId, entryId, beforeRevision);
    }
}
