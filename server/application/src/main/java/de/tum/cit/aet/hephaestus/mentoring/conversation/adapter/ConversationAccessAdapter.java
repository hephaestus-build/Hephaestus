package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ConversationAccessAdapter implements ConversationAccess {
    private final ConversationRepository conversations;
    private final ConversationScopeFence scope;
    private final ConversationContextFence context;
    private final ConversationEntryRepository entries;

    @Override
    public void shareHistory(long workspaceId, long accountId) {
        scope.share(workspaceId, accountId);
    }

    @Override
    public boolean tryShareContext(long workspaceId) {
        return context.tryShare(workspaceId);
    }

    @Override
    public List<UUID> treeIds(long workspaceId, long accountId) {
        return conversations.findTreeIds(workspaceId, accountId);
    }

    @Override
    public long accountId(long workspaceId, UUID conversationId) {
        return findAccountId(workspaceId, conversationId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
    }

    @Override
    public Optional<Long> findAccountId(long workspaceId, UUID conversationId) {
        return conversations.findAccountIdByIdAndWorkspaceId(conversationId, workspaceId);
    }

    @Override
    public boolean answered(long workspaceId, UUID turnId) {
        return entries
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(workspaceId, turnId, ConversationEntry.Kind.ANSWER)
                .stream()
                .anyMatch(entry -> !entry.isRedacted());
    }
}
