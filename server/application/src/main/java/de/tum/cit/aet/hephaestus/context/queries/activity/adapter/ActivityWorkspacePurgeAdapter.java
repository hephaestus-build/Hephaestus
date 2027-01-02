package de.tum.cit.aet.hephaestus.context.queries.activity.adapter;

import de.tum.cit.aet.hephaestus.context.queries.activity.ActivityAutomationRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes which accounts a workspace treats as automation when the workspace is purged. */
@Component
@RequiredArgsConstructor
public class ActivityWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final ActivityAutomationRepository automation;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        automation.deleteAllById_WorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return 100;
    }
}
