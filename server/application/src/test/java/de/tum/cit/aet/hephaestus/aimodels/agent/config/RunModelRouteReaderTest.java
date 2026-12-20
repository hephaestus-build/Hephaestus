package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A server's own call goes only to the model that the caller's route names. */
@Tag("unit")
class RunModelRouteReaderTest {
    private static final long WORKSPACE = 3L;
    private static final long ASSIGNMENT = 5L;
    private static final LlmModelResolver.ConnectionRef REF =
            new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE);
    private static final ResolvedLlmModel MODEL = new ResolvedLlmModel(
            "https://models.invalid", "anthropic-messages", "upstream-11", 32_000, 2_048, null, true);

    private final WorkspaceModelAssignmentRepository assignments = mock(WorkspaceModelAssignmentRepository.class);
    private final LlmModelResolver models = mock(LlmModelResolver.class);
    private final WorkspaceModelAssignment assignment = mock(WorkspaceModelAssignment.class);
    private final RunModelRouteReader routes = new RunModelRouteReader(assignments, models);

    @BeforeEach
    void setUp() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE, ASSIGNMENT)).thenReturn(Optional.of(assignment));
        when(models.connectionRef(assignment)).thenReturn(REF);
        when(models.resolveIfAvailable(assignment)).thenReturn(MODEL);
    }

    @Test
    void shouldReadTheModelOfTheRoute() {
        assertThat(routes.read(route(UsageFundingSource.WORKSPACE, 11L)))
                .contains(new RunModelRouteReader.Routed(REF, MODEL));
    }

    /** The assignment may name another model by the time of the call; the two catalogs number their models apart. */
    @Test
    void shouldReadNoModelOnceTheAssignmentNamesAnother() {
        assertThat(routes.read(route(UsageFundingSource.WORKSPACE, 99L))).isEmpty();
        assertThat(routes.read(route(UsageFundingSource.INSTANCE, 11L)))
                .as("the same ids in the other catalogue")
                .isEmpty();
    }

    @Test
    void shouldReadNoModelThatIsDisabledOrWhoseAssignmentIsGone() {
        when(models.resolveIfAvailable(assignment)).thenReturn(null);
        assertThat(routes.read(route(UsageFundingSource.WORKSPACE, 11L))).isEmpty();

        when(assignments.findByWorkspaceIdAndId(WORKSPACE, ASSIGNMENT)).thenReturn(Optional.empty());
        assertThat(routes.read(route(UsageFundingSource.WORKSPACE, 11L))).isEmpty();
    }

    private static ModelRoute route(UsageFundingSource catalog, long model) {
        return new ModelRoute(
                WORKSPACE,
                ASSIGNMENT,
                UsageFundingSource.WORKSPACE,
                DataHandlingTier.IN_HOUSE,
                new ModelTarget(catalog, 12L, model, WORKSPACE));
    }
}
