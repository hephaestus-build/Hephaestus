package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Erasure recovery deletes a restored message again as the developer's delete did. */
@Component
@ConditionalOnServerRole
class ConversationMessageRecoveryAdapter implements RestoredMessageDeletions {
    private final ConversationEntryService entries;
    private final ConversationRedaction redaction;

    ConversationMessageRecoveryAdapter(ConversationEntryService entries, ConversationRedaction redaction) {
        this.entries = entries;
        this.redaction = redaction;
    }

    /** A listed entry that is not the developer's own message stops the recovery: the manifest names it wrongly. */
    @Override
    @Transactional
    public boolean deleteAgain(long workspaceId, UUID entryId) {
        var entry = entries.find(workspaceId, entryId);
        if (entry.isEmpty() || entry.get().isRedacted()) return false;
        entries.deleteMessage(workspaceId, entryId);
        return true;
    }

    @Override
    @Transactional
    public void eraseBeforeRevision(long workspaceId, UUID entryId, long beforeRevision) {
        var restored = entries.find(workspaceId, entryId);
        if (restored.isEmpty()) return;
        var entry = restored.get();
        if (!ConversationEntryService.isSlackQuestion(entry))
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_EDITABLE);
        if (entry.isRedacted() || entry.getRevision() >= beforeRevision) return;
        // The restore can predate an account merge. The restored owner holds the copies and the export.
        // Like a live edit, remove copies but keep answers that read the earlier words.
        redaction.removeHistory(workspaceId, entry.getAccountId(), List.of(entryId));
    }
}
