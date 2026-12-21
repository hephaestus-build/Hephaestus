package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ClosedWorkspaceErasureAdapter implements ClosedWorkspaceErasure {
    private final WorkspaceRepository workspaces;
    private final WorkspaceLifecycleService lifecycle;

    @Override
    @Transactional(readOnly = true)
    public List<DueErasure> due(Instant now) {
        return workspaces.findDueForErasure(now);
    }

    @Override
    public boolean eraseIfDue(long workspaceId, Instant now) {
        return lifecycle.eraseClosedWorkspace(workspaceId, now);
    }
}
