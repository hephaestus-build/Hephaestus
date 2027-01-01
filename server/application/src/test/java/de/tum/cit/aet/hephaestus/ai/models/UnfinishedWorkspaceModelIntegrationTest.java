package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Unfinished review models in active workspaces. */
class UnfinishedWorkspaceModelIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private Workspaces activeWorkspaces;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceConnections;

    @Autowired
    private WorkspaceLlmModelRepository workspaceModels;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceModelAssignmentRepository assignments;

    private WorkspaceLlmModel workspaceModel(Workspace workspace, String slug) {
        WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(workspace.getId());
        connection.setSlug(slug + "-conn");
        connection.setDisplayName("Course gateway");
        connection.setBaseUrl(LlmCatalogTestFixtures.PUBLIC_BASE_URL);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        connection = workspaceConnections.save(connection);
        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(workspace.getId());
        model.setConnection(connection);
        model.setSlug(slug);
        model.setDisplayName("Course model");
        model.setUpstreamModelId(slug + "-upstream");
        model.setEnabled(true);
        return workspaceModels.save(model);
    }

    private Workspace workspace(String slug) {
        return createWorkspace(slug, "Workspace " + slug, slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
    }

    private List<Long> unforcedWorkspaceReviewModels() {
        return assignments
                .findUnforcedWorkspaceModels(
                        ModelPurpose.PRACTICE_REVIEW,
                        activeWorkspaces.active().stream()
                                .filter(workspace -> !workspace.personal())
                                .map(WorkspaceFacts::id)
                                .toList())
                .stream()
                .map(WorkspaceModelAssignmentRepository.UnforcedModel::getId)
                .toList();
    }

    @Test
    void shouldCountAnUntestedReviewModelOnlyWhileItsWorkspaceIsActive() {
        Workspace workspace = workspace("gauge-active");
        WorkspaceLlmModel model = workspaceModel(workspace, "gauge-active-model");
        WorkspaceModelAssignment assignment = new WorkspaceModelAssignment();
        assignment.setWorkspaceId(workspace.getId());
        assignment.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        assignment.setWorkspaceModel(model);
        assignments.save(assignment);
        assertThat(unforcedWorkspaceReviewModels()).contains(model.getId());

        // The gauge and its alert omit workspaces that cannot run reviews.
        workspace.suspend();
        workspaceRepository.save(workspace);

        assertThat(unforcedWorkspaceReviewModels()).doesNotContain(model.getId());
    }
}
