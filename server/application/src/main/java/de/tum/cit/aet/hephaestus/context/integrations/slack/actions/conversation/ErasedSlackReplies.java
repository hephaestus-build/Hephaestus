package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionState;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.LaneAction;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final RunningActions running;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, ErasureReplyOutcome> remove(
            long workspaceId, List<String> locators, Instant since, Duration limit) {
        var byKey = new LinkedHashMap<String, List<String>>();
        for (String locator : locators)
            byKey.computeIfAbsent(key(locator), _ -> new ArrayList<>()).add(locator);
        if (byKey.isEmpty()) return Map.of();
        revisions.lockByKeys(workspaceId, byKey.keySet());
        var found = actions.byKeys(workspaceId, byKey.keySet());
        var outcomes = new HashMap<String, ErasureReplyOutcome>();
        byKey.forEach((key, open) -> remove(workspaceId, open, since, limit, found.get(key), outcomes));
        return outcomes;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean anyRunning(List<String> locators) {
        return running.anyRunningByKey(
                locators.stream().map(ErasedSlackReplies::key).toList());
    }

    private static String key(String locator) {
        return SlackReplyRemovals.replyKey(SlackReplyDeletion.questionOf(locator));
    }

    /**
     * Two locators can name one message, when an earlier send recorded no DM. The action deletes by one of them at a
     * time, in their order, so an end that did not remove the message answers only the first one.
     */
    private void remove(
            long workspaceId,
            List<String> open,
            Instant since,
            Duration limit,
            @Nullable LaneAction action,
            Map<String, ErasureReplyOutcome> outcomes) {
        String next = open.getFirst();
        if (action != null && action.stopReason() == null) return;
        if (action != null) {
            var outcome = outcome(action);
            // A deleted message is gone for every erasure. Any other end answers only a request before it.
            if (outcome.removed()) {
                open.forEach(locator -> outcomes.put(locator, outcome));
                return;
            }
            if (!action.createdAt().isBefore(since)) {
                outcomes.put(next, outcome);
                if (open.size() == 1) return;
                next = open.get(1);
            }
        }
        posts.eraseReply(
                workspaceId,
                SlackReplyDeletion.questionOf(next),
                next,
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
