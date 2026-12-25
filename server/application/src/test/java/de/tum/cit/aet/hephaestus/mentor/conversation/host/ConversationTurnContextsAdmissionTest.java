package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** A turn whose admitted rates AI Models cannot read gets no context, as a turn without an admission does. */
class ConversationTurnContextsAdmissionTest extends BaseUnitTest {

    private static final TurnAttempt TURN =
            new TurnAttempt(UUID.randomUUID(), 7L, 11L, UUID.randomUUID(), 1, UUID.randomUUID());

    @Mock
    private ConversationTurnContextStore turns;

    @Mock
    private RunModelStarts models;

    @Mock
    private ConversationContextPathBuilder paths;

    private ConversationTurnContexts contexts;

    @BeforeEach
    void setUp() {
        contexts = new ConversationTurnContexts(
                paths,
                mock(TurnSituation.class),
                turns,
                mock(ConversationSearch.class),
                mock(ConversationService.class),
                mock(WorkspaceContextBuilder.class),
                mock(AssessmentPort.class),
                mock(ConversationClaims.class),
                new JsonMapper(),
                Clock.systemUTC(),
                mock(TurnContextLoads.class),
                models,
                mock(RecordedScmWork.class));
    }

    @Test
    void shouldRefuseTheContextWhenAiModelsCannotReadTheAdmittedRates() {
        JsonNode price = JsonNodeFactory.instance.objectNode().put("pricingState", "NOT_A_STATE");
        JsonNode admission = new ConversationTurnAdmission(
                        "model-1",
                        price,
                        new ConversationTurnAdmission.Route(
                                "openai-responses", "https://models.example/v1", UsageFundingSource.WORKSPACE, 1L, 2L),
                        null,
                        null,
                        null)
                .toJson();
        when(turns.admission(TURN.workspaceId(), TURN.turnId())).thenReturn(admission);
        when(models.isPrice(price)).thenReturn(false);

        assertThatThrownBy(() -> contexts.context(TURN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has no admitted model");
        verify(models).isPrice(price);
        verifyNoInteractions(paths);
    }

    @Test
    void shouldRefuseTheContextWhenTheTurnCarriesNoAdmission() {
        when(turns.admission(TURN.workspaceId(), TURN.turnId())).thenReturn(null);

        assertThatThrownBy(() -> contexts.context(TURN)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(models, paths);
    }
}
