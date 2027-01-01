package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Erases each closed workspace whose erasure date has passed. Only an owner sets the date, and a closed workspace never
 * becomes active or connects a tool again. So its own state decides, and the job does not ask GitHub: an installation
 * that exists there can belong to other workspaces. A workspace that cannot be erased yet, for example because a
 * review still runs, stays for the next run, and the overdue gauge reports it to the operator.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Erases the closed workspaces of all organizations at their erasure dates")
class ClosedWorkspaceErasureJob {

    private static final Logger log = LoggerFactory.getLogger(ClosedWorkspaceErasureJob.class);

    private final WorkspaceRepository workspaces;
    private final WorkspaceLifecycleService lifecycle;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 15 4 * * *")
    @SchedulerLock(name = "closed-workspace-erasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void eraseDue() {
        eraseDue(Instant.now());
    }

    /** One run without the scheduler lock. */
    void eraseDue(Instant now) {
        for (var workspace : workspaces.findDueForErasure(now)) {
            long workspaceId = workspace.getId();
            try {
                if (lifecycle.eraseClosedWorkspace(workspaceId, now)) {
                    log.info("Erased closed workspace at its erasure date: workspaceId={}", workspaceId);
                }
            } catch (RuntimeException e) {
                log.warn(
                        "Kept closed workspace past its erasure date: workspaceId={}, errorType={}",
                        workspaceId,
                        e.getClass().getName(),
                        e);
            }
        }
    }
}
