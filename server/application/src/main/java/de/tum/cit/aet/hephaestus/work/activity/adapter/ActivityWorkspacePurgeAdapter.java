package de.tum.cit.aet.hephaestus.work.activity.adapter;

import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomationRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import org.springframework.stereotype.Component;

/**
 * Adapter that handles activity event cleanup when a workspace is purged.
 *
 * <p>This contributor deletes all activity events associated with a workspace
 * during the purge operation. Activity events can be large in number, so this
 * uses a bulk delete query for efficiency.
 */
@Component
public class ActivityWorkspacePurgeAdapter implements WorkspacePurgeContributor {

    private final ActivityEventRepository activityEventRepository;
    private final ActivityAutomationRepository automation;

    public ActivityWorkspacePurgeAdapter(
            ActivityEventRepository activityEventRepository, ActivityAutomationRepository automation) {
        this.activityEventRepository = activityEventRepository;
        this.automation = automation;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        automation.deleteAllById_WorkspaceId(workspaceId);
        activityEventRepository.deleteAllByWorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        // Activity events should be deleted after workspace settings but before
        // repository monitors (which activity events may reference indirectly)
        return 100;
    }
}
