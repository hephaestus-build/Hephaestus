package de.tum.cit.aet.hephaestus.mentor.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.LaneAction;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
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

/**
 * Takes a reply out of Slack for a person's erasure, on the action of its post, so that each message has one action. Only
 * a removal for an erasure has a last time, which tells it from the removal for a deleted question.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasedSlackReplies implements ErasureReplyRemovals {
    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ConversationSlackReplies posts;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, ErasureReplyOutcome> remove(long workspaceId, List<Reply> replies, Duration limit) {
        var byKey = new LinkedHashMap<String, List<Reply>>();
        for (var reply : replies)
            byKey.computeIfAbsent(
                            ConversationSlackReplies.replyKey(SlackReplyDeletion.questionOf(reply.locator())),
                            _ -> new ArrayList<>())
                    .add(reply);
        if (byKey.isEmpty()) return Map.of();
        revisions.lockByKeys(workspaceId, byKey.keySet());
        var found = actions.byKeys(workspaceId, byKey.keySet());
        var outcomes = new HashMap<UUID, ErasureReplyOutcome>();
        byKey.forEach((key, open) -> remove(workspaceId, key, open, limit, found.get(key), outcomes));
        return outcomes;
    }

    /**
     * Two locators can name one message, when an earlier send recorded no DM. The action deletes by one of them at a
     * time, in their order, so an end that did not remove the message answers only the first one.
     */
    private void remove(
            long workspaceId,
            String key,
            List<Reply> open,
            Duration limit,
            @Nullable LaneAction action,
            Map<UUID, ErasureReplyOutcome> outcomes) {
        var next = open.getFirst();
        if (action != null && action.stopReason() == null) {
            // Another live action ends first. The next pass asks then.
            if (action.wanted() != Wanted.GONE
                    || action.expiresAt() != null
                    || action.state() != ActionState.ADMITTED) return;
            var _ = actions.withdraw(workspaceId, key);
        } else if (action != null && action.wanted() == Wanted.GONE && action.expiresAt() != null) {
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
                action,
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
