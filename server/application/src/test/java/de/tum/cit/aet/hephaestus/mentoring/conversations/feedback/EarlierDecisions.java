package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision.FeedbackDecisionRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an earlier release stored when somebody withdrew or restored feedback: the decision and the queued send. A
 * previously queued withdrawal still runs. A previously queued reversal makes no provider write.
 */
public final class EarlierDecisions {

    private EarlierDecisions() {}

    public static void withdraw(ApplicationContext context, long workspaceId, UUID feedbackId, long actorId) {
        decide(context, workspaceId, feedbackId, actorId, FeedbackDecisionAction.WITHDRAW);
    }

    public static void restore(ApplicationContext context, long workspaceId, UUID feedbackId, long actorId) {
        decide(context, workspaceId, feedbackId, actorId, FeedbackDecisionAction.RESTORE);
    }

    public static void decide(
            ApplicationContext context,
            long workspaceId,
            UUID feedbackId,
            long actorId,
            FeedbackDecisionAction action) {
        var feedback = context.getBean(FeedbackRepository.class);
        var copies = context.getBean(FeedbackCopyRepository.class);
        var sends = context.getBean(FeedbackSendQueue.class);
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(_ -> {
            var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow();
            context.getBean(FeedbackDecisionRepository.class)
                    .saveAndFlush(FeedbackDecision.builder()
                            .id(UUID.randomUUID())
                            .workspaceId(workspaceId)
                            .feedbackId(feedbackId)
                            .action(action)
                            .actorAccountId(actorId)
                            .note("Decided in an earlier release.")
                            .decidedAt(context.getBean(Clock.class).instant())
                            .build());
            if (row.getDestination() != FeedbackDestination.ON_WORK) return;
            boolean waits = sends.current(workspaceId, feedbackId)
                    .filter(send -> send.getState() != FeedbackSendState.DONE)
                    .isPresent();
            if (!waits
                    && copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                            .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                    || copy.getState() == FeedbackCopyState.RETRACTED))
                sends.queue(
                        feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow(),
                        FeedbackSendAction.RETRACT,
                        FeedbackSendState.PENDING);
        });
    }
}
