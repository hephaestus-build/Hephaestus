package de.tum.cit.aet.hephaestus.delivery.notices;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
class NoticeUpdates {
    private final ConnectionNotices notices;
    private final ActiveWorkspaceIds workspaces;

    @ApplicationModuleListener
    public void onProblem(ConnectionProblemChangedEvent event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onDisconnect(ConnectionLifecycleEvent.Deactivated event) {
        notices.refresh(event.workspaceId());
    }

    @ApplicationModuleListener
    public void onConnect(ConnectionAccessRestoredEvent event) {
        if (event.initial()) notices.refresh(event.workspaceId());
    }

    /** A server of the previous release can change a problem without a publication for these listeners. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    @SchedulerLock(name = "workspace-notices", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Each active team workspace gets its own transaction and owner binding")
    public void reconcile() {
        for (long workspaceId : workspaces.activeTeamWorkspaceIds()) {
            try {
                notices.refresh(workspaceId);
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not update workspace notices: workspaceId={}, errorType={}",
                        workspaceId,
                        failure.getClass().getName());
            }
        }
    }
}
