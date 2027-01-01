package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Finishes the owners' workspace deletions that failed or whose server stopped in the middle. The connections of such
 * a workspace may be gone already, so nothing else ends its deletion. A deletion that cannot end yet, for example
 * because a sync still runs, stays for the next run, and the overdue gauge reports it to the operator.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Finishes the deletions that owners of all workspaces asked for")
class WorkspaceDeletionJob {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceDeletionJob.class);

    /** A deletion that runs this long can still be at work. A second one beside it is safe, but a waste. */
    static final Duration RUNNING = Duration.ofMinutes(15);

    private final WorkspaceRepository workspaces;
    private final WorkspaceLifecycleService lifecycle;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT1M")
    @SchedulerLock(name = "workspace-deletion", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void finishStopped() {
        finishStopped(Instant.now().minus(RUNNING));
    }

    /** One run without the scheduler lock, over the deletions that started before {@code time}. */
    void finishStopped(Instant time) {
        for (long workspaceId : workspaces.findStoppedDeletions(time)) {
            try {
                if (lifecycle.finishStoppedDeletion(workspaceId, time)) {
                    log.info("Finished stopped workspace deletion: workspaceId={}", workspaceId);
                }
            } catch (RuntimeException e) {
                log.warn(
                        "Kept workspace that its owner deleted: workspaceId={}, errorType={}",
                        workspaceId,
                        e.getClass().getName(),
                        e);
            }
        }
    }
}
