package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelWorkspaceGrantRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceModelPurgeContributorTest extends BaseUnitTest {
    @Mock
    private WorkspaceModelAssignmentRepository assignments;

    @Mock
    private WorkspaceLlmModelRepository models;

    @Mock
    private WorkspaceLlmConnectionRepository connections;

    @Mock
    private LlmModelWorkspaceGrantRepository grants;

    @Test
    void shouldDeleteEachRowBeforeTheRowItReferences() {
        new WorkspaceModelPurgeContributor(assignments, models, connections, grants).deleteWorkspaceData(42L);

        var order = inOrder(assignments, models, connections, grants);
        order.verify(assignments).deleteAllByWorkspaceId(42L);
        order.verify(models).deleteAllByWorkspaceId(42L);
        order.verify(connections).deleteAllByWorkspaceId(42L);
        order.verify(grants).deleteAllByWorkspaceId(42L);
    }
}
