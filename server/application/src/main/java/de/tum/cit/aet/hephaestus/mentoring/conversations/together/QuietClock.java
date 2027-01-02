package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.ScheduledStep;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Ends a person's quiet time when its day comes, so each session that waited for it hears it. */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("Quiet times end by the clock in every workspace; each ends inside its own workspace")
public class QuietClock {
    private static final MentoringLog LOG = MentoringLog.of(QuietClock.class);

    private final ItemPlans plans;
    private final Clock clock;

    public QuietClock(ItemPlans plans, Clock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "person-quiet-clock", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    public void endWhatIsOver() {
        end(clock.instant());
    }

    /** Each quiet time ends in a step of its own, so one that fails does not keep the others. */
    public int end(Instant now) {
        var ended = new AtomicInteger();
        for (long workspaceId : plans.workspacesWithQuietOver(now)) {
            ScheduledStep.run(LOG, workspaceId, () -> {
                for (ItemPlans.Over over : plans.quietTimesOver(workspaceId, now)) {
                    ScheduledStep.run(LOG, workspaceId, () -> {
                        if (plans.endQuietTime(over, now)) {
                            ended.incrementAndGet();
                        }
                    });
                }
            });
        }
        return ended.get();
    }
}
