package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
    public boolean deleteAgain(long workspaceId, long accountId, Instant through, @Nullable List<UUID> entryIds) {
        return deletions.deleteAgain(workspaceId, accountId, through, entryIds);
    }
}
