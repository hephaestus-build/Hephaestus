package de.tum.cit.aet.hephaestus.mentoring.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.OverdueFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.SweepRowFailures;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationFeedbackTtlSweeper {
    static final int TTL_DAYS = 14;
    private static final Logger log = LoggerFactory.getLogger(ConversationFeedbackTtlSweeper.class);
    private final FeedbackRepository feedback;
    private final ConversationFeedbackTtlPurger expiry;
    private final OverdueFeedback overdue;
    private final Clock clock;

    @WorkspaceAgnostic("Finds the workspaces with feedback that waited too long; each ends inside its own workspace")
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT1H")
    public void sweep() {
        var cutoff = clock.instant().minus(Duration.ofDays(TTL_DAYS));
        for (long workspaceId : feedback.expiredConversationWorkspaces(cutoff))
            expireWorkspaceBefore(workspaceId, cutoff);
        overdue.end();
    }

    /** Each row expires in its own transaction, so a row that cannot expire holds back only itself. */
    public int expireWorkspaceBefore(long workspaceId, Instant cutoff) {
        int count = 0;
        for (UUID id : feedback.findExpiredConversation(workspaceId, cutoff).stream()
                .map(Feedback::getId)
                .sorted(Comparator.comparing(UUID::toString))
                .toList()) {
            try {
                count += expiry.expire(workspaceId, id, cutoff);
            } catch (RuntimeException failure) {
                SweepRowFailures.skipUnlessTransient(log, "conversation-feedback-expiry", workspaceId, id, failure);
            }
        }
        return count;
    }
}
