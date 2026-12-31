package de.tum.cit.aet.hephaestus.work.activity.adapter;

import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomationRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import org.springframework.stereotype.Component;

/** Deletes the marks for automated accounts of a purged workspace. */
@Component
public class ActivityWorkspacePurgeAdapter implements WorkspacePurgeContributor {

    private final ActivityAutomationRepository automation;

    public ActivityWorkspacePurgeAdapter(ActivityAutomationRepository automation) {
        this.automation = automation;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        automation.deleteAllById_WorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return 100;
    }
}
