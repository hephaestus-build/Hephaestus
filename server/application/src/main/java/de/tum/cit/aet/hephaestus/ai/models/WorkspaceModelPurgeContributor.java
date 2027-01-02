package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes a purged workspace's assignments, models, connections and grants of shared models. */
@Component
@RequiredArgsConstructor
class WorkspaceModelPurgeContributor implements WorkspacePurgeContributor {
    private final WorkspaceModelAssignmentRepository assignments;
    private final WorkspaceLlmModelRepository models;
    private final WorkspaceLlmConnectionRepository connections;
    private final LlmModelWorkspaceGrantRepository grants;

    // An assignment references its model, and a model its connection.
    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        assignments.deleteAllByWorkspaceId(workspaceId);
        models.deleteAllByWorkspaceId(workspaceId);
        connections.deleteAllByWorkspaceId(workspaceId);
        grants.deleteAllByWorkspaceId(workspaceId);
    }

    /** After the runs that use the models. */
    @Override
    public int getOrder() {
        return -51;
    }
}
