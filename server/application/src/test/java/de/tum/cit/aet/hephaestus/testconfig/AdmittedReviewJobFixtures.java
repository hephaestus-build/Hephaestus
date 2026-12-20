package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Team review and conversation assignments for feedback delivery tests. */
public final class AdmittedReviewJobFixtures {

    private AdmittedReviewJobFixtures() {}

    public static JsonNode snapshot(
            Workspace workspace,
            LlmConnectionRepository connections,
            LlmModelRepository models,
            WorkspaceModelAssignmentRepository bindings,
            LlmModelResolver resolver,
            ObjectMapper mapper) {
        var existing = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                workspace.getId(), ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED);
        if (existing.isPresent())
            return ConfigSnapshot.from(existing.get(), resolver).toJson(mapper);

        // Slugs are unique per instance; earlier tests' rows are still there.
        String slug = "review-delivery-" + workspace.getId();
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        var model = models.save(LlmCatalogTestFixtures.model(connection, slug, "test-model"));
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspace(workspace);
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setInstanceModel(model);
        return ConfigSnapshot.from(bindings.saveAndFlush(binding), resolver).toJson(mapper);
    }

    /** A team review can use an undeclared model, but a conversation needs a model a member can choose. */
    public static WorkspaceModelAssignment conversationBinding(
            Workspace workspace,
            LlmConnectionRepository connections,
            LlmModelRepository models,
            WorkspaceModelAssignmentRepository bindings) {
        var existing = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                workspace.getId(), ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD);
        if (existing.isPresent()) return existing.get();

        String slug = "conversation-delivery-" + workspace.getId();
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        var model = models.save(LlmCatalogTestFixtures.cloudModel(connection, slug, "test-model"));
        return bindings.saveAndFlush(LlmCatalogTestFixtures.conversationBinding(workspace, model));
    }
}
