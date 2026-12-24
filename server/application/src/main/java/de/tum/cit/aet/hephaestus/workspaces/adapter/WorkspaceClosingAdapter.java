package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceClosing;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkspaceClosingAdapter implements WorkspaceClosing {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceClosingAdapter.class);

    private final WorkspaceRepository workspaces;

    @Override
    public boolean close(long workspaceId) {
        var workspace = workspaces.findByIdForUpdate(workspaceId).orElseThrow();
        boolean changed = workspace.close();
        workspaces.save(workspace);
        return changed;
    }

    @Override
    public void reopen(long workspaceId) {
        var workspace = workspaces.findByIdForUpdate(workspaceId).orElseThrow();
        if (!workspace.reopen()) return;
        workspaces.save(workspace);
        log.info("Reopened workspace after reinstall: workspaceId={}", workspaceId);
    }

    @Override
    public boolean isClosed(long workspaceId) {
        return workspaces.findById(workspaceId).map(Workspace::getClosingAt).isPresent();
    }

    @Override
    public boolean isBeingDeleted(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(Workspace::getDeletionRequestedAt)
                .isPresent();
    }
}
