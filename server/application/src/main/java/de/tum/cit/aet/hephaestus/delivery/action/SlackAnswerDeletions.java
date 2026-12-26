package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A deletion of the installed bot's answer stops the outbox from posting it again. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackAnswerDeletions {
    private final AgentActionRepository actions;
    private final ActionStore store;

    private final SlackMessageAdapter.Owner owner;

    /** Hold all conversations before the first action. Only a running attempt reports its own end. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removed(long workspaceId, String team, String channel, @Nullable String deliveryKey) {
        var answers = actions.slackAnswers(workspaceId, team, channel, deliveryKey);
        if (answers.isEmpty()) return;
        for (var answer : answers)
            owner.hold(new ActionRef(
                    answer.getId(), workspaceId, ActionKind.valueOf(answer.getKind()), answer.getIdempotencyKey()));
        var ids = answers.stream().map(AgentActionRepository.RefRow::getId).toList();
        var live = actions.lockSlackAnswers(workspaceId, team, channel, deliveryKey, ids);
        if (live.isEmpty()) return;
        // A mark blocks the repeat. Without a mark the repeat is reserved and must stop before it writes.
        actions.blockRemovedAnswers(workspaceId, live);
        for (var ended : store.withdrawUnmarked(workspaceId, live))
            ended.ended().ifPresent(owner::ended);
    }
}
