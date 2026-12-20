package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

/** A run reads AI Models' routing through {@link RunModelRoutesAdapter} with every fact and no other answer. */
class RunModelRoutesAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final LlmModelResolver.ConnectionRef TEAM_MODEL =
            new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 3L, 11L, WORKSPACE_ID);

    @Mock
    private MemberAiRoutingAdapter routing;

    @Mock
    private LlmModelResolver models;

    private RunModelRoutesAdapter routes;

    @BeforeEach
    void setUp() {
        routes = new RunModelRoutesAdapter(routing, models);
    }

    private static WorkspaceModelAssignment assignment(long id, DataHandlingTier tier) {
        var workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        var assignment = new WorkspaceModelAssignment();
        assignment.setId(id);
        assignment.setWorkspace(workspace);
        assignment.setDataHandlingTier(tier);
        assignment.setInstanceModel(new LlmModel());
        return assignment;
    }

    @Test
    void shouldCarryTheAssignmentFactsOfTheRouteForOneDeveloper() {
        var assignment = assignment(5L, DataHandlingTier.IN_HOUSE);
        when(routing.binding(WORKSPACE_ID, ModelPurpose.CONVERSATION, 21L)).thenReturn(Optional.of(assignment));
        when(models.connectionRef(assignment)).thenReturn(TEAM_MODEL);

        assertThat(routes.route(WORKSPACE_ID, RunModelUse.CONVERSATION, 21L))
                .contains(new ModelRoute(
                        WORKSPACE_ID,
                        5L,
                        UsageFundingSource.INSTANCE,
                        DataHandlingTier.IN_HOUSE,
                        new ModelTarget(UsageFundingSource.INSTANCE, 3L, 11L, WORKSPACE_ID)));
    }

    @Test
    void shouldRouteAReviewOfPeopleOnThePracticeReviewAssignments() {
        List<@Nullable Long> people = Arrays.asList(21L, null);
        var assignment = assignment(6L, DataHandlingTier.CLOUD);
        when(routing.bindingForPeople(WORKSPACE_ID, ModelPurpose.PRACTICE_REVIEW, people))
                .thenReturn(Optional.of(assignment));
        when(models.connectionRef(assignment)).thenReturn(LlmModelResolver.ConnectionRef.NONE);

        assertThat(routes.routeForPeople(WORKSPACE_ID, RunModelUse.PRACTICE_REVIEW, people))
                .map(ModelRoute::target)
                .contains(ModelTarget.NONE);
    }

    @Test
    void shouldFindNoRouteWhenAiModelsRoutesNone() {
        when(routing.binding(WORKSPACE_ID, ModelPurpose.PRACTICE_REVIEW, null)).thenReturn(Optional.empty());

        assertThat(routes.route(WORKSPACE_ID, RunModelUse.PRACTICE_REVIEW, null))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(RunModelUse.class)
    void shouldAskAboutAChoiceForThePurposeOfTheRun(RunModelUse use) {
        List<@Nullable Long> nobody = Collections.singletonList(null);
        when(routing.choiceExcludesEveryReadyModel(WORKSPACE_ID, RunModelRoutesAdapter.purpose(use), nobody))
                .thenReturn(true);

        assertThat(routes.choiceExcludesEveryReadyModel(WORKSPACE_ID, use, nobody))
                .isTrue();
    }

    @Test
    void shouldCheckTheSameModelThatTheTargetNames() {
        when(routing.allowsInReview(WORKSPACE_ID, 21L, TEAM_MODEL)).thenReturn(true);
        when(routing.isTeamModel(WORKSPACE_ID, LlmModelResolver.ConnectionRef.NONE))
                .thenReturn(false);

        var target = RunModelRoutesAdapter.target(TEAM_MODEL);
        assertThat(routes.allowsInReview(WORKSPACE_ID, 21L, target)).isTrue();
        assertThat(routes.isTeamModel(WORKSPACE_ID, ModelTarget.NONE)).isFalse();
    }

    @Test
    void shouldKeepEveryFieldNullnessAndEqualityAcrossTheSeam() {
        var partial = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, null, 11L, null);

        assertThat(RunModelRoutesAdapter.ref(RunModelRoutesAdapter.target(partial)))
                .isEqualTo(partial);
        assertThat(RunModelRoutesAdapter.target(LlmModelResolver.ConnectionRef.NONE))
                .isEqualTo(ModelTarget.NONE);
        assertThat(RunModelRoutesAdapter.ref(ModelTarget.NONE)).isEqualTo(LlmModelResolver.ConnectionRef.NONE);
        assertThat(RunModelRoutesAdapter.target(TEAM_MODEL))
                .isEqualTo(new ModelTarget(UsageFundingSource.INSTANCE, 3L, 11L, WORKSPACE_ID))
                .hasSameHashCodeAs(new ModelTarget(UsageFundingSource.INSTANCE, 3L, 11L, WORKSPACE_ID));
    }
}
