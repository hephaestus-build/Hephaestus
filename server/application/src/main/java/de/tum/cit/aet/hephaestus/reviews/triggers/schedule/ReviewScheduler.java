package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@ConditionalOnServerRole
@Component
@ConditionalOnProperty("hephaestus.runtime.url")
@WorkspaceAgnostic("Due schedules are opened for every workspace on the instance")
public class ReviewScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReviewScheduler.class);

    private static final int PAGE_SIZE = 20;

    /** Under the lock's ten minutes, and past it the next tick picks up what is still due. */
    private static final Duration TICK_BUDGET = Duration.ofMinutes(5);

    private final Workspaces workspaces;
    private final ReviewScheduleRepository scheduleRepository;
    private final ReviewScheduleBatchOpener opener;
    private final Clock clock;

    public ReviewScheduler(
            Workspaces workspaces,
            ReviewScheduleRepository scheduleRepository,
            ReviewScheduleBatchOpener opener,
            Clock clock) {
        this.workspaces = workspaces;
        this.clock = clock;
        this.scheduleRepository = scheduleRepository;
        this.opener = opener;
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 5, initialDelay = 3, timeUnit = TimeUnit.MINUTES)
    @SchedulerLock(name = "review-schedule-scheduler", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void tick() {
        Instant now = clock.instant();
        Instant deadline = Instant.now().plus(TICK_BUDGET);
        // The moment of a schedule can be read only in its workspace. A schedule of a paused workspace moves on too.
        for (long workspace : workspaces.allIds()) {
            if (!Instant.now().isBefore(deadline)) return;
            try {
                OrganizationJobs.workspace(workspace).run(() -> openDue(workspace, now, deadline));
            } catch (RuntimeException e) {
                log.warn("Due review schedules could not be read: workspaceId={}", workspace, e);
            }
        }
    }

    private void openDue(long workspace, Instant now, Instant deadline) {
        // A schedule that could not even be deferred stays due, so one read of it is the end of the work.
        Set<UUID> tried = new HashSet<>();
        List<ReviewSchedule> due;
        do {
            due = scheduleRepository.findDue(workspace, now, PageRequest.ofSize(PAGE_SIZE)).stream()
                    .filter(schedule -> tried.add(schedule.getId()))
                    .toList();
            openAll(due, now);
        } while (!due.isEmpty() && Instant.now().isBefore(deadline));
    }

    private void openAll(List<ReviewSchedule> due, Instant now) {
        for (ReviewSchedule schedule : due) {
            try {
                ReviewScheduleOutcome outcome = opener.openDueRun(schedule.getId(), now);
                if (outcome != ReviewScheduleOutcome.OPENED) {
                    log.debug("Review schedule skipped: scheduleId={}, outcome={}", schedule.getId(), outcome);
                }
            } catch (RuntimeException e) {
                // The failed transaction rolled its own advance back, so without deferAfterFailure the
                // schedule stays due and would retry itself forever.
                log.warn(
                        "Review schedule failed to open, deferring to the next occurrence: scheduleId={}",
                        schedule.getId(),
                        e);
                try {
                    opener.deferAfterFailure(schedule.getId(), now);
                } catch (RuntimeException deferFailure) {
                    log.warn("Review schedule could not be deferred: scheduleId={}", schedule.getId(), deferFailure);
                }
            }
        }
    }
}
