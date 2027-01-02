package de.tum.cit.aet.hephaestus.ai.models.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A workspace has a ready model while one enabled assignment has an available model. */
class ReadyModelTest extends BaseUnitTest {

    @Mock
    private WorkspaceModelAssignmentRepository bindingRepository;

    @Mock
    private LlmModelResolver resolver;

    private RunModelRoutes routes;

    @BeforeEach
    void setUp() {
        routes = new RunModelRoutesAdapter(
                new MemberAiRoutingAdapter(
                        bindingRepository,
                        mock(MemberAiPreferences.class),
                        resolver,
                        mock(WorkspaceQueries.class),
                        mock(Removals.class),
                        () -> true),
                resolver);
    }

    private WorkspaceModelAssignment binding(boolean enabled) {
        WorkspaceModelAssignment b = new WorkspaceModelAssignment();
        b.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        b.setEnabled(enabled);
        return b;
    }

    @Test
    void unboundPracticeIsNotRunnable() {
        when(bindingRepository.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of());
        assertThat(routes.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).isFalse();
    }

    @Test
    void disabledBindingIsNotRunnable() {
        when(bindingRepository.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(binding(false)));
        assertThat(routes.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).isFalse();
    }

    @Test
    void enabledBindingWithRevokedModelIsNotRunnable() {
        WorkspaceModelAssignment b = binding(true);
        when(bindingRepository.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(b));
        when(resolver.isAvailable(b)).thenReturn(false);
        assertThat(routes.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).isFalse();
    }

    @Test
    void enabledBindingWithAvailableModelIsRunnable() {
        WorkspaceModelAssignment b = binding(true);
        when(bindingRepository.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(b));
        when(resolver.isAvailable(b)).thenReturn(true);
        assertThat(routes.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).isTrue();
    }
}
