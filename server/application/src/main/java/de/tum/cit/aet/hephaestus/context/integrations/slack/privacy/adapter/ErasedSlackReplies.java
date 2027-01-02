package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.LaneAction;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation.SlackReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Waits for any live removal and reuses a confirmed deletion across erasure requests. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasedSlackReplies implements ErasureReplyRemovals {
    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final SlackReplyRemovals posts;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, ErasureReplyOutcome> remove(long workspaceId, List<Reply> replies, Duration limit) {
        var byKey = new LinkedHashMap<String, List<Reply>>();
        for (var reply : replies)
            byKey.computeIfAbsent(
                            SlackReplyRemovals.replyKey(SlackReplyDeletion.questionOf(reply.locator())),
                            _ -> new ArrayList<>())
                    .add(reply);
        if (byKey.isEmpty()) return Map.of();
        revisions.lockByKeys(workspaceId, byKey.keySet());
        var found = actions.byKeys(workspaceId, byKey.keySet());
        var outcomes = new HashMap<UUID, ErasureReplyOutcome>();
        byKey.forEach((key, open) -> remove(workspaceId, open, limit, found.get(key), outcomes));
        return outcomes;
    }

    /**
     * Two locators can name one message, when an earlier send recorded no DM. The action deletes by one of them at a
     * time, in their order, so an end that did not remove the message answers only the first one.
     */
    private void remove(
            long workspaceId,
            List<Reply> open,
            Duration limit,
            @Nullable LaneAction action,
            Map<UUID, ErasureReplyOutcome> outcomes) {
        var next = open.getFirst();
        if (action != null && action.stopReason() == null) return;
        if (action != null) {
            var outcome = outcome(action);
            // A deleted message is gone for every erasure. Any other end answers only a request before it.
            if (outcome.removed()) {
                open.forEach(reply -> outcomes.put(reply.id(), outcome));
                return;
            }
            if (!action.createdAt().isBefore(next.recordedAt())) {
                outcomes.put(next.id(), outcome);
                if (open.size() == 1) return;
                next = open.get(1);
            }
        }
        posts.eraseReply(
                workspaceId,
                SlackReplyDeletion.questionOf(next.locator()),
                next.locator(),
                Instant.now().plus(limit));
    }

    private static ErasureReplyOutcome outcome(LaneAction ended) {
        if (ended.state() == ActionState.DONE) return ErasureReplyOutcome.DELETED;
        if (ended.state() == ActionState.UNCERTAIN) return ErasureReplyOutcome.NOT_CONFIRMED_GONE;
        ActionStopReason reason = ended.stopReason();
        if (reason == ActionStopReason.NOT_CONFIGURED) return ErasureReplyOutcome.NOT_CONFIGURED;
        return reason == ActionStopReason.REJECTED
                ? ErasureReplyOutcome.NOT_DELETABLE
                : ErasureReplyOutcome.DELETE_RETRY_EXHAUSTED;
    }
}
