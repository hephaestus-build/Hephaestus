package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.runtime.SweepRowFailures;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Rechecks mark removals that could not address their work when the mark changed. */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
class FeedbackMarkRecovery {
    private static final Logger log = LoggerFactory.getLogger(FeedbackMarkRecovery.class);

    private final FeedbackRepository feedback;
    private final FeedbackMarkListener marks;

    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT5M")
    void reconsider() {
        for (long workspaceId : feedback.workspacesAwaitingMarkRestoration(FeedbackMarkListener.AWAITING_WORK))
            reconsiderWorkspace(workspaceId);
    }

    void reconsiderWorkspace(long workspaceId) {
        for (UUID id : feedback.awaitingMarkRestoration(workspaceId, FeedbackMarkListener.AWAITING_WORK)) {
            try {
                marks.reconsider(workspaceId, id);
            } catch (RuntimeException failure) {
                SweepRowFailures.skipUnlessTransient(log, "feedback-mark-restoration", workspaceId, id, failure);
            }
        }
    }
}
