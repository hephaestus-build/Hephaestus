package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelWorkspaceGrantRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes a purged workspace's model assignments, models, connections and grants of shared models. */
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
