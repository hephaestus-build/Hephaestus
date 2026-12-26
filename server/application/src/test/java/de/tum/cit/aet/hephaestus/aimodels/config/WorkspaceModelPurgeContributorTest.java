package de.tum.cit.aet.hephaestus.aimodels.config;

import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelWorkspaceGrantRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.WorkspaceBudgets;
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

    @Mock
    private WorkspaceBudgets budgets;

    @Test
    void shouldDeleteEachRowBeforeTheRowItReferences() {
        new WorkspaceModelPurgeContributor(budgets, assignments, models, connections, grants).deleteWorkspaceData(42L);

        var order = inOrder(budgets, assignments, models, connections, grants);
        order.verify(budgets).purge(42L);
        order.verify(assignments).deleteAllByWorkspaceId(42L);
        order.verify(models).deleteAllByWorkspaceId(42L);
        order.verify(connections).deleteAllByWorkspaceId(42L);
        order.verify(grants).deleteAllByWorkspaceId(42L);
    }
}
