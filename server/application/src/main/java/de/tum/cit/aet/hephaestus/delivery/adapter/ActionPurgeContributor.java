package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes a purged workspace's outbox, live actions included. An action of the instance names no workspace and stays. */
@Component
@RequiredArgsConstructor
class ActionPurgeContributor implements WorkspacePurgeContributor {
    private final AgentActions actions;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        actions.eraseWorkspace(workspaceId);
    }

    /** Before every domain row: an attempt that ends holds its action and then waits for the row that it serves. */
    @Override
    public int getOrder() {
        return -310;
    }
}
