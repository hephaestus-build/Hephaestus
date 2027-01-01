package de.tum.cit.aet.hephaestus.context.commands.adapter;

import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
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

    /** After every domain row: an attempt holds the row that it serves and then waits for its action. */
    @Override
    public int getOrder() {
        return 1000;
    }
}
