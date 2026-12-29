package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceActivity;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Changes the status under the workspace lock. A resume must not restore an earlier authorization. */
@Component
@RequiredArgsConstructor
public class WorkspaceTransitions {

    private final ApplicationEventPublisher events;
    private final WorkspaceRepository workspaces;
    private final WorkspaceActivity activity;

    boolean suspend(Workspace workspace) {
        return change(workspace, workspace::suspend);
    }

    public boolean close(Workspace workspace) {
        return change(workspace, workspace::close);
    }

    boolean requestDeletion(Workspace workspace, Instant now) {
        return change(workspace, () -> workspace.requestDeletion(now));
    }

    void markPurged(Workspace workspace) {
        change(workspace, workspace::markPurged);
    }

    private boolean change(Workspace workspace, BooleanSupplier transition) {
        var before = workspace.getStatus();
        boolean changed = transition.getAsBoolean();
        if (before == WorkspaceStatus.ACTIVE && workspace.getStatus() != WorkspaceStatus.ACTIVE) {
            leftActive(workspace.getId());
        }
        return changed;
    }

    void suspendPersonalSpace(long workspaceId) {
        // The guarded update takes the row lock and compares the stored status in one statement.
        if (workspaces.suspendPersonalSpace(workspaceId) == 1) leftActive(workspaceId);
    }

    private void leftActive(long workspaceId) {
        activity.workspaceLeftActive(workspaceId);
    }

    /** Returns whether this call ended a pause. The caller holds the row and saves it. */
    boolean resume(Workspace workspace) {
        if (!workspace.resume()) return false;
        events.publishEvent(new WorkspaceResumedEvent(workspace.getId()));
        return true;
    }
}
