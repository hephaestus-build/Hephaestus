package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The tool-choice test at start, driven by calling it: the test profile starts no background work. */
class LlmModelToolChoiceStartupIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    @AfterEach
    void resetCapabilityProbe() {
        reset(capabilityProbe);
    }

    @Autowired
    private ActiveWorkspaceIds activeWorkspaces;

    @Autowired
    private LlmModelToolChoiceStartup startup;

    @Autowired
    private LlmModelCapabilityProbe capabilityProbe;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceConnections;

    @Autowired
    private WorkspaceLlmModelRepository workspaceModels;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceModelAssignmentRepository assignments;

    private LlmModel instanceModel(String slug, @Nullable Boolean forcedToolChoice) {
        LlmConnection connection = connections.save(LlmCatalogTestFixtures.connection(slug + "-conn"));
        LlmModel model = LlmCatalogTestFixtures.model(connection, slug, slug + "-upstream");
        model.setForcedToolChoice(forcedToolChoice);
        return models.save(model);
    }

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

    private static LlmModelResolver.ConnectionRef ofModel(Long modelId) {
        return argThat(ref -> ref != null && modelId.equals(ref.modelId()));
    }

    private @Nullable Boolean stored(LlmModel model) {
        return models.findById(model.getId()).orElseThrow().getForcedToolChoice();
    }

    private @Nullable Boolean stored(WorkspaceLlmModel model) {
        return workspaceModels
                .findByIdAndWorkspaceId(model.getId(), model.getWorkspaceId())
                .orElseThrow()
                .getForcedToolChoice();
    }

    @Test
    void shouldTestAnUntestedModelAndLeaveATestedOneAlone() {
        LlmModel untested = instanceModel("start-untested", null);
        LlmModel tested = instanceModel("start-tested", true);
        when(capabilityProbe.probe(ofModel(untested.getId()), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.finished(false));

        startup.testUntestedModels();

        assertThat(stored(untested)).isFalse();
        assertThat(stored(tested)).isTrue();
        verify(capabilityProbe, never()).probe(ofModel(tested.getId()), any(), anyString());
    }

    @Test
    void shouldLeaveAModelUntestedWhenItsTestDoesNotFinish() {
        LlmModel model = instanceModel("start-failing", null);
        when(capabilityProbe.probe(ofModel(model.getId()), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.AUTH));

        startup.testUntestedModels();

        verify(capabilityProbe).probe(ofModel(model.getId()), any(), anyString());
        assertThat(stored(model)).isNull();
    }

    @Test
    void shouldTestAWorkspaceModelWithItsOwnConnectionUnderItsOwnWorkspace() {
        Workspace workspace = workspace("start-own");
        WorkspaceLlmModel model = workspaceModel(workspace, "start-own-model");
        AtomicReference<@Nullable Long> contextWorkspace = new AtomicReference<>();
        when(capabilityProbe.probe(ofModel(model.getId()), any(), anyString())).thenAnswer(call -> {
            var context = WorkspaceContextHolder.getContext();
            contextWorkspace.set(context == null ? null : context.id());
            return LlmModelCapabilitiesDTO.finished(true);
        });

        startup.testUntestedModels();

        assertThat(stored(model)).isTrue();
        assertThat(contextWorkspace.get()).isEqualTo(workspace.getId());
        verify(capabilityProbe)
                .probe(
                        argThat(ref -> ref != null
                                && ref.scope() == UsageFundingSource.WORKSPACE
                                && workspace.getId().equals(ref.workspaceId())
                                && model.getConnection().getId().equals(ref.connectionId())),
                        any(),
                        anyString());
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    /** Records, for each model, the workspace of the thread's context and the connection that its test ran with. */
    private void answerWithContext(
            WorkspaceLlmModel model,
            boolean forced,
            Map<Long, @Nullable Long> contexts,
            Map<Long, @Nullable Long> connections) {
        when(capabilityProbe.probe(ofModel(model.getId()), any(), anyString())).thenAnswer(call -> {
            var context = WorkspaceContextHolder.getContext();
            LlmModelResolver.ConnectionRef ref = call.getArgument(0);
            contexts.put(model.getId(), context == null ? null : context.id());
            connections.put(model.getId(), ref.connectionId());
            return LlmModelCapabilitiesDTO.finished(forced);
        });
    }

    @Test
    void shouldTestTheModelsOfTwoWorkspacesEachUnderItsOwnWorkspaceAndStoreEachOnItsOwnRow() {
        Workspace first = workspace("start-first");
        Workspace second = workspace("start-second");
        WorkspaceLlmModel firstModel = workspaceModel(first, "start-first-model");
        WorkspaceLlmModel secondModel = workspaceModel(second, "start-second-model");
        Map<Long, @Nullable Long> contexts = new HashMap<>();
        Map<Long, @Nullable Long> connectionsUsed = new HashMap<>();
        // Different answers, so a result stored on the other workspace's row shows.
        answerWithContext(firstModel, true, contexts, connectionsUsed);
        answerWithContext(secondModel, false, contexts, connectionsUsed);

        startup.testUntestedModels();

        assertThat(contexts)
                .containsEntry(firstModel.getId(), first.getId())
                .containsEntry(secondModel.getId(), second.getId());
        assertThat(connectionsUsed)
                .containsEntry(firstModel.getId(), firstModel.getConnection().getId())
                .containsEntry(secondModel.getId(), secondModel.getConnection().getId());
        assertThat(stored(firstModel)).isTrue();
        assertThat(stored(secondModel)).isFalse();
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    @Test
    void shouldStillTestTheNextWorkspaceWhenARuleOfOneWorkspaceRefusesItsCalls() {
        // The pass goes in workspace order, so the refused workspace comes first.
        Workspace refused = workspace("start-refused-first");
        Workspace open = workspace("start-open-second");
        WorkspaceLlmModel refusedModel = workspaceModel(refused, "start-refused-first-model");
        WorkspaceLlmModel openModel = workspaceModel(open, "start-open-second-model");
        when(capabilityProbe.refusal(ofModel(refusedModel.getId()))).thenReturn("BUDGET");
        Map<Long, @Nullable Long> contexts = new HashMap<>();
        answerWithContext(openModel, true, contexts, new HashMap<>());

        startup.testUntestedModels();

        verify(capabilityProbe, never()).probe(ofModel(refusedModel.getId()), any(), anyString());
        assertThat(stored(refusedModel)).isNull();
        assertThat(contexts).containsEntry(openModel.getId(), open.getId());
        assertThat(stored(openModel)).isTrue();
    }

    @Test
    void shouldSendNoTestWhenARuleOfTheWorkspaceRefusesItsCalls() {
        Workspace workspace = workspace("start-refused");
        WorkspaceLlmModel model = workspaceModel(workspace, "start-refused-model");
        when(capabilityProbe.refusal(ofModel(model.getId()))).thenReturn("BUDGET");

        startup.testUntestedModels();

        verify(capabilityProbe, never()).probe(ofModel(model.getId()), any(), anyString());
        assertThat(stored(model)).isNull();
    }

    @Test
    void shouldSendNoTestForAModelOfAPausedWorkspace() {
        Workspace workspace = workspace("start-paused");
        WorkspaceLlmModel model = workspaceModel(workspace, "start-paused-model");
        workspace.suspend();
        workspaceRepository.save(workspace);

        startup.testUntestedModels();

        verify(capabilityProbe, never()).refusal(ofModel(model.getId()));
        verify(capabilityProbe, never()).probe(ofModel(model.getId()), any(), anyString());
        assertThat(stored(model)).isNull();
    }

    private List<Long> unforcedWorkspaceReviewModels() {
        return assignments
                .findUnforcedWorkspaceModels(ModelPurpose.PRACTICE_REVIEW, activeWorkspaces.activeTeamWorkspaceIds())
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

        // The start pass does not test a paused workspace's models, so the gauge and its alert must not count them.
        workspace.suspend();
        workspaceRepository.save(workspace);

        assertThat(unforcedWorkspaceReviewModels()).doesNotContain(model.getId());
    }
}
