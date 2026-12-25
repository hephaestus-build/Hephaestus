package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A deletion of the installed bot's answer stops the outbox from posting it again. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackAnswerDeletions {
    private final AgentActionRepository actions;

    /** A marked post can only read back. An unmarked retry may already be on its way to the fence. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removed(long workspaceId, String team, String channel, String deliveryKey) {
        actions.lockSlackAnswer(workspaceId, team, channel, deliveryKey).ifPresent(id -> {
            if (actions.blockRemovedAnswer(workspaceId, id) == 0) actions.withdraw(workspaceId, List.of(id));
        });
    }
}
