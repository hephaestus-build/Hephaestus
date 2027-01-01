package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Queues the readback of each copy that stopped an erasure or a purge, so nobody has to ask for it. In a
 * suspended workspace nobody could: its pages do not open. A readback that ended without an answer is not repeated
 * here, because the next one would meet the same provider. An administrator can still ask for one. The audit trail records
 * only that one: nobody asked for these.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class UnresolvedCopyChecks {
    /**
     * The rest of the key of a send that found a started copy, so it reads back and writes nothing. No send edits a
     * copy now, but the ended ones stay in the history.
     */
    private static final Pattern READBACK = Pattern.compile("[0-9a-f-]{36}:(?:POST|EDIT)");

    private final FeedbackRepository feedback;
    private final AgentActions actions;
    private final FeedbackSendQueue sends;
    private final PlatformTransactionManager transactions;

    /**
     * Whether a feedback's newest send only read the provider back and ended without an answer: its attempts ran out, or
     * its work can no longer be read. A readback that failed gave no answer either, whatever stopped it. The first send
     * of a copy does not count, because its work can be readable by now.
     */
    static boolean unanswered(AgentActions actions, long workspaceId, UUID feedbackId) {
        String prefix = FeedbackSendQueue.ownerPrefix(feedbackId);
        return actions.newestWithKeyPrefix(workspaceId, prefix)
                .filter(newest -> (newest.state() == ActionState.UNCERTAIN || newest.state() == ActionState.FAILED)
                        && READBACK.matcher(newest.idempotencyKey().substring(prefix.length()))
                                .matches())
                .isPresent();
    }

    /**
     * The stop that asks for the checks usually rolls its transaction back, so they start after either end. Each has a
     * callback of its own: Spring logs one that fails and goes on with the next.
     */
    void start(long workspaceId, List<UUID> feedbackIds) {
        feedbackIds.forEach(id -> TransactionCallbacks.afterCompletion(() -> check(workspaceId, id)));
    }

    /** Queues the readback of one copy now, in a transaction of its own. */
    void check(long workspaceId, UUID feedbackId) {
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            transaction.executeWithoutResult(status -> feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId)
                    .filter(row -> !unanswered(actions, workspaceId, feedbackId))
                    .ifPresent(sends::recheck));
        } catch (ResponseStatusException runs) {
            // A send that runs reads the copy back itself, and a copy that settled since needs no readback.
            log.atDebug()
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                    .addKeyValue("feedback.id", feedbackId)
                    .log("An unresolved copy needs no new readback");
        }
    }
}
