package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The two statements that adopt a work copy after a restore: lock it, then replace it while it is unstarted. */
@Component
@RequiredArgsConstructor
class ActionRestoreWrites {
    private final AgentActionRepository actions;

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentActions.RestoreCopy> lockCopyForRestore(long workspaceId, UUID id, long accountId) {
        return actions.lockCopyForRestore(workspaceId, id, accountId)
                .map(action -> new AgentActions.RestoreCopy(
                        action.getLaneKey(),
                        action.getIdempotencyKey(),
                        action.getState(),
                        action.getWriteStartedAt() != null,
                        action.getPayload()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replaceUnstartedCopy(long workspaceId, UUID id) {
        return actions.replaceUnstartedCopy(workspaceId, id) == 1;
    }
}
