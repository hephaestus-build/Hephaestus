package de.tum.cit.aet.hephaestus.ai.privacy.config;

import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelWorkspaceGrantRepository;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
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
