package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeGuard;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Ends the admin's pause of a workspace: asks the guards first, and announces the resume. */
@Component
class WorkspaceResumption {

    private final List<WorkspaceResumeGuard> guards;
    private final ApplicationEventPublisher events;

    WorkspaceResumption(List<WorkspaceResumeGuard> guards, ApplicationEventPublisher events) {
        this.guards = guards;
        this.events = events;
    }

    /** Returns whether this call ended a pause. The caller holds the row and saves it. */
    boolean resume(Workspace workspace) {
        long workspaceId = workspace.getId();
        if (workspace.getStatus() == WorkspaceStatus.SUSPENDED) {
            guards.forEach(guard -> guard.verifyResumable(workspaceId));
        }
        if (!workspace.resume()) return false;
        events.publishEvent(new WorkspaceResumedEvent(workspaceId));
        return true;
    }
}
