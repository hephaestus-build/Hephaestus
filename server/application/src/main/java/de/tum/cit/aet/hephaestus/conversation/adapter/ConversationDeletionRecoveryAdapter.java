package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Erasure recovery deletes a restored conversation again as the developer's delete did. */
@Component
@ConditionalOnServerRole
class ConversationDeletionRecoveryAdapter implements RestoredConversationDeletions {
    private final ConversationDeletions deletions;

    ConversationDeletionRecoveryAdapter(ConversationDeletions deletions) {
        this.deletions = deletions;
    }

    @Override
    public boolean deleteAgain(long workspaceId, long accountId, Instant through) {
        return deletions.deleteAgain(workspaceId, accountId, through);
    }
}
