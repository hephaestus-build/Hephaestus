package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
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
