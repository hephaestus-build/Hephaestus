package de.tum.cit.aet.hephaestus.context.connections.notices;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
class NoticeUpdates {
    private final ConnectionNotices notices;
    private final Workspaces workspaces;
    private final ApplicationEventPublisher events;

    @ApplicationModuleListener
    public void onProblem(ConnectionProblemChangedEvent event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onDisconnect(ConnectionLifecycleEvent.Deactivated event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onErasure(ConnectionLifecycleEvent.DataErased event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onConnect(ConnectionAccessRestoredEvent event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onResume(WorkspaceResumedEvent event) {
        notices.refresh(event.workspaceId());
    }

    record CheckDue() {}

    /** Fills the list at startup and repairs missed updates, including webhook problems that end without an event. */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    @SchedulerLock(name = "workspace-notices", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Requests a check of all active team workspaces")
    @Transactional
    public void requestCheck() {
        events.publishEvent(new CheckDue());
    }

    /** One publication per pass gives a failed check the same retries and alerts as a missed update. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void reconcile(CheckDue event) {
        int failed = 0;
        for (var workspace : workspaces.active()) {
            if (workspace.personal()) continue;
            long workspaceId = workspace.id();
            try {
                OrganizationJobs.workspace(workspaceId).run(() -> notices.refresh(workspaceId));
            } catch (RuntimeException failure) {
                failed++;
                log.warn(
                        "Could not update workspace notices: workspaceId={}, errorType={}",
                        workspaceId,
                        failure.getClass().getName());
            }
        }
        if (failed > 0) throw new IllegalStateException("Workspaces whose notices could not be updated: " + failed);
    }
}
