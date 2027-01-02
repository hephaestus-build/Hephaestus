package de.tum.cit.aet.hephaestus.mentoring.sessions.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionRuntime;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

class DefaultConversationReadinessQueryTest extends BaseUnitTest {

    @Mock
    private PersonalSessionRuntime runtime;

    @Mock
    private RunModelRoutes routes;

    @Mock
    private WorkspaceRepository workspaceRepository;

    private DefaultConversationReadinessQuery query;

    @BeforeEach
    void setUp() {
        Workspace workspace = new Workspace();
        workspace.resume();
        lenient().when(runtime.isPresent()).thenReturn(true);
        lenient().when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));
        query = new DefaultConversationReadinessQuery(
                runtime, routes, WorkspacePortFixtures.queries(workspaceRepository));
    }

    @ParameterizedTest
    @CsvSource({"IN_HOUSE, true", "CLOUD, true", "UNDECLARED, false"})
    void shouldReportReadyOnlyForARouteThatCanAnswerSomeone(DataHandlingTier tier, boolean expected) {
        when(routes.route(1L, RunModelUse.CONVERSATION, null))
                .thenReturn(Optional.of(new ModelRoute(1L, 10L, UsageFundingSource.INSTANCE, tier, ModelTarget.NONE)));

        assertThat(query.isReady(1L)).isEqualTo(expected);
    }

    /** The workspace has a model that answers somebody. Whether it answers this person depends on their own AI choice. */
    @Test
    void shouldAnswerAPersonOnlyWhileTheirOwnChoiceReachesAModel() {
        var route = new ModelRoute(1L, 10L, UsageFundingSource.INSTANCE, DataHandlingTier.CLOUD, ModelTarget.NONE);
        when(routes.route(1L, RunModelUse.CONVERSATION, null)).thenReturn(Optional.of(route));
        when(routes.route(1L, RunModelUse.CONVERSATION, 7L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(route));

        assertThat(query.isReady(1L)).isTrue();
        assertThat(query.answers(1L, 7L))
                .as("no choice, or one that reaches no model")
                .isFalse();
        assertThat(query.answers(1L, 7L)).isTrue();
    }

    @Test
    void shouldNotReportReadyWithoutARuntimeWhateverModelIsReady() {
        when(runtime.isPresent()).thenReturn(false);

        assertThat(query.isReady(1L)).isFalse();
        assertThat(query.answers(1L, 7L)).isFalse();
        verifyNoInteractions(routes);
    }

    @Test
    void shouldNotReportReadyWithoutARoute() {
        when(routes.route(1L, RunModelUse.CONVERSATION, null)).thenReturn(Optional.empty());

        assertThat(query.isReady(1L)).isFalse();
    }

    @Test
    void shouldNotReportReadyWithoutLookingAtRoutesWhenWorkspaceIsSuspended() {
        Workspace workspace = new Workspace();
        workspace.suspend();
        when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));

        assertThat(query.isReady(1L)).isFalse();
        verifyNoInteractions(routes);
    }

    @Test
    void shouldNotReportReadyWhenWorkspaceIsMissing() {
        when(workspaceRepository.findById(1L)).thenReturn(Optional.empty());

        assertThat(query.isReady(1L)).isFalse();
        verifyNoInteractions(routes);
    }

    @Test
    void shouldFailClosedWhenWorkspaceCannotBeRead() {
        when(workspaceRepository.findById(1L)).thenThrow(new IllegalStateException("database unavailable"));

        assertThat(query.isReady(1L)).isFalse();
    }

    @Test
    void shouldFailClosedWhenTheRouteCannotBeRead() {
        when(routes.route(1L, RunModelUse.CONVERSATION, null))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertThat(query.isReady(1L)).isFalse();
    }
}
