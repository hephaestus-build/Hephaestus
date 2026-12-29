package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Ends the admin's pause of a workspace and announces the resume. */
@Component
@RequiredArgsConstructor
class WorkspaceResumption {

    private final ApplicationEventPublisher events;

    /** Returns whether this call ended a pause. The caller holds the row and saves it. */
    boolean resume(Workspace workspace) {
        if (!workspace.resume()) return false;
        events.publishEvent(new WorkspaceResumedEvent(workspace.getId()));
        return true;
    }
}
