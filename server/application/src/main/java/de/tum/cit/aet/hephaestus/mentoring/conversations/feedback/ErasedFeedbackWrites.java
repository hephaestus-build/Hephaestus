package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import java.util.Collection;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

/**
 * The uncertain writes of deleted feedback. An unresolved write holds the lane of its work until a check proves it, and
 * the check needs the feedback and its copies. Each path that deletes feedback releases the writes in the same
 * transaction.
 *
 * <p>The caller holds the lock of the feedback or deleted it first. A send that ends in parallel waits for that lock,
 * finds no feedback, and releases its own write.
 */
@Slf4j
public final class ErasedFeedbackWrites {
    private ErasedFeedbackWrites() {}

    public static void release(AgentActions actions, long workspaceId, Collection<UUID> feedbackIds) {
        int released = actions.resolveErased(
                workspaceId,
                feedbackIds.stream().map(FeedbackSendQueue::ownerPrefix).toList());
        if (released > 0)
            log.atInfo()
                    .addKeyValue("event.name", "feedback.uncertain_writes.erased")
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                    .addKeyValue("feedback.writes", released)
                    .log("Ended the hold of uncertain writes whose feedback is deleted");
    }
}
