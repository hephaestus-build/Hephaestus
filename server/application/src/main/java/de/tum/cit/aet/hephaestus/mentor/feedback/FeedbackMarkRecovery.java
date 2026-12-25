package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.SweepRowFailures;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Rechecks mark removals that could not address or read their work when the mark changed. */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
class FeedbackMarkRecovery {
    private static final Logger log = LoggerFactory.getLogger(FeedbackMarkRecovery.class);

    private final FeedbackRepository feedback;
    private final FeedbackMarkListener marks;

    private final WorkspaceLookup workspaces;

    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT5M")
    @SchedulerLock(name = "feedback-mark-restoration", lockAtMostFor = "PT10M", lockAtLeastFor = "PT4M")
    public void reconsider() {
        for (var context : workspaces.activeContexts()) reconsiderWorkspace(context);
    }

    void reconsiderWorkspace(WorkspaceContext context) {
        long workspaceId = context.id();
        WorkspaceContextHolder.setContext(context);
        try {
            for (UUID id : feedback.awaitingMarkRestoration(workspaceId, FeedbackMarkListener.AWAITING_WORK)) {
                try {
                    marks.reconsider(workspaceId, id);
                } catch (RuntimeException failure) {
                    SweepRowFailures.skipUnlessTransient(log, "feedback-mark-restoration", workspaceId, id, failure);
                }
            }
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }
}
