package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The context fence for practices and integration erasers, which may not depend on the conversation module. */
@Component
@RequiredArgsConstructor
class ConversationContextLocksAdapter implements ConversationContextLocks {
    private final ConversationContextFence fence;

    @Override
    public void exclude(Collection<Long> workspaceIds) {
        fence.exclude(workspaceIds);
    }

    @Override
    public boolean tryExclude(long workspaceId) {
        return fence.tryExclude(workspaceId);
    }

    @Override
    public void requireExcluded(long workspaceId) {
        if (!fence.heldExclusively(workspaceId))
            throw new IllegalStateException(
                    "An eraser must hold the context fence of workspace " + workspaceId + " before its practices rows");
    }
}
