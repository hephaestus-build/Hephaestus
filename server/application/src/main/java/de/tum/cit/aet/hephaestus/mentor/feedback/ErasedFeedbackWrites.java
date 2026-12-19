package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import java.util.Collection;
import java.util.UUID;

/**
 * The uncertain writes of deleted feedback. An unresolved write holds the lane of its work until a check proves it, and
 * the check needs the feedback and its copies. Each path that deletes feedback and keeps its actions releases the
 * writes in the same transaction. The deletion of a workspace needs no release: its actions go too.
 *
 * <p>The caller holds the lock of the feedback or deleted it first. A send that ends in parallel waits for that lock,
 * finds no feedback, and releases its own write.
 */
public final class ErasedFeedbackWrites {
    private ErasedFeedbackWrites() {}

    public static void release(AgentActions actions, long workspaceId, Collection<UUID> feedbackIds) {
        actions.resolveErased(
                workspaceId,
                feedbackIds.stream().map(FeedbackSendQueue::ownerPrefix).toList());
    }
}
