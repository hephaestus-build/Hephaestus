package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ConversationContextShareAdapter implements ConversationContextShare {
    private final ConversationContextFence fence;

    @Override
    public boolean tryShare(long workspaceId) {
        return fence.tryShare(workspaceId);
    }
}
