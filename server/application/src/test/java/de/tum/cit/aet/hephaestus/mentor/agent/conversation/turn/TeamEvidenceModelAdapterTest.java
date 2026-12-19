package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class TeamEvidenceModelAdapterTest extends BaseUnitTest {

    private static final ModelTarget TARGET = new ModelTarget(UsageFundingSource.INSTANCE, 3L, 4L, 1L);

    @Mock
    RunModelRoutes routes;

    @Test
    void shouldAdmitTeamEvidenceWhenTheAccountsConversationRouteIsTheTeamModel() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 7L)).thenReturn(Optional.of(route()));
        when(routes.isTeamModel(1L, TARGET)).thenReturn(true);

        assertThat(new TeamEvidenceModelAdapter(routes).admitsNow(1L, 7L)).isTrue();
    }

    @Test
    void shouldRefuseTeamEvidenceWhenTheAccountsConversationRouteIsAnotherModel() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 7L)).thenReturn(Optional.of(route()));
        when(routes.isTeamModel(1L, TARGET)).thenReturn(false);

        assertThat(new TeamEvidenceModelAdapter(routes).admitsNow(1L, 7L)).isFalse();
    }

    @Test
    void shouldRefuseTeamEvidenceWhenTheAccountHasNoConversationRoute() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 7L)).thenReturn(Optional.empty());

        assertThat(new TeamEvidenceModelAdapter(routes).admitsNow(1L, 7L)).isFalse();
        verify(routes, never()).isTeamModel(any(Long.class), any(ModelTarget.class));
    }

    private static ModelRoute route() {
        return new ModelRoute(1L, 11L, UsageFundingSource.INSTANCE, DataHandlingTier.CLOUD, TARGET);
    }
}
