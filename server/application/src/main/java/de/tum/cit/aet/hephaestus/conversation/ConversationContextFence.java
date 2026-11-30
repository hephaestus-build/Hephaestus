package de.tum.cit.aet.hephaestus.conversation;

import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders a change to what a workspace's turns may read against the turns' handoffs that are in flight. An eraser holds
 * it exclusively from before it selects what it erases until it commits, and its revocation commits with it. A handoff
 * shares it, so the eraser waits for it and then sees what it wrote, and a handoff after the commit finds its sandbox
 * revoked. The place of this lock among the others is in {@code docs/contributor/transactions.mdx} § Lock in one order.
 */
@Component
@RequiredArgsConstructor
public class ConversationContextFence {

    private final ConversationRepository conversations;

    /**
     * Holds the fence of each workspace exclusively, in id order, until the transaction ends. The caller takes it after
     * its own account, request and integration rows, and before any other row of the order.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclude(Collection<Long> workspaceIds) {
        workspaceIds.stream().distinct().sorted().forEach(workspaceId -> conversations.lockScope(key(workspaceId)));
    }

    /**
     * Shares the workspace's fence until the transaction ends, without waiting.
     *
     * @return {@code false} while an eraser holds or waits for it: the caller refuses and asks for a retry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryShare(long workspaceId) {
        return conversations.tryShare(key(workspaceId));
    }

    /** Shares the workspace's fence until the transaction ends, waiting for an eraser within the lock bound. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void share(long workspaceId) {
        conversations.shareHistory(key(workspaceId));
    }

    private static String key(long workspaceId) {
        return "conversation-context:" + workspaceId;
    }
}
