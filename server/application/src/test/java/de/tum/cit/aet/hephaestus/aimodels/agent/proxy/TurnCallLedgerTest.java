package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TurnCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** A turn's model call opens at the rates its admission froze, and at unknown rates when they cannot be read. */
class TurnCallLedgerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final LlmPriceSnapshot PRICE = new LlmPriceSnapshot(
            UsageFundingSource.WORKSPACE,
            UsagePricingState.PRICED,
            1L,
            null,
            new BigDecimal("3.500000"),
            new BigDecimal("15.000000"),
            null,
            null);

    @Mock
    private LlmUsageRecorder recorder;

    @Mock
    private ConversationTurnAccess turns;

    private ProxyCallLedger ledger;
    private final UUID turnId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ledger = new ProxyCallLedger(
                mock(LlmAdmissionService.class),
                mock(ProductFeedbackDraftCalls.class),
                recorder,
                mock(AgentRuns.class),
                CallOwnerFixtures.owners(TurnCallFixtures.calls(
                        turns,
                        mock(ConversationScopeFence.class),
                        mock(ConversationSandboxRevocations.class),
                        mock(AgentRuns.class),
                        mock(RunModelRoutes.class))),
                mock(ProxyBudgetGate.class),
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                transactions);
        when(recorder.open(any())).thenReturn(UUID.randomUUID());
    }

    private LlmUsageRecorder.OpenCall openWith(JsonNode admission) {
        when(turns.find(WORKSPACE_ID, turnId))
                .thenReturn(Optional.of(new ConversationTurnAccess.TurnState(
                        turnId,
                        UUID.randomUUID(),
                        2,
                        ConversationTurn.Status.RUNNING,
                        ConversationTurn.Surface.APP,
                        Instant.EPOCH,
                        admission)));
        var routing = new ProxyRouting(
                "conversation-turn:" + turnId,
                "openai-responses",
                "https://models.example/v1",
                UsageFundingSource.WORKSPACE,
                1L,
                2L,
                WORKSPACE_ID,
                new ProxyRouting.BilledAttempt(UsageSourceType.CONVERSATION_TURN, turnId, 2, UUID.randomUUID()),
                null,
                null);
        ledger.open(routing, new ProxyCallLedger.Bound(80, null), "model-1", null);
        var opened = ArgumentCaptor.forClass(LlmUsageRecorder.OpenCall.class);
        verify(recorder).open(opened.capture());
        return opened.getValue();
    }

    private static ObjectNode admission(JsonNode price) {
        return (ObjectNode) new ConversationTurnAdmission(
                        "model-1",
                        price,
                        new ConversationTurnAdmission.Route(
                                "openai-responses", "https://models.example/v1", UsageFundingSource.WORKSPACE, 1L, 2L),
                        null,
                        null,
                        null)
                .toJson();
    }

    @Test
    void shouldOpenATurnsCallAtTheRatesItsAdmissionFroze() {
        var opened = openWith(admission(LlmPriceJson.write(PRICE)));

        assertThat(opened.model()).isEqualTo("model-1");
        assertThat(opened.price()).isEqualTo(PRICE);
    }

    @Test
    void shouldOpenATurnsCallAtUnknownRatesWhenItsRatesCannotBeRead() {
        var broken = admission(LlmPriceJson.write(PRICE));
        ((ObjectNode) broken.path("price")).put("pricingState", "NOT_A_STATE");

        var opened = openWith(broken);

        assertThat(opened.model()).isEqualTo(FrozenCharge.UNKNOWN.model());
        assertThat(opened.price()).isEqualTo(LlmPriceSnapshot.unpricedInstance());
    }

    @Test
    void shouldOpenATurnsCallAtUnknownRatesWhenItsAdmissionHasNoRates() {
        var missing = admission(LlmPriceJson.write(PRICE));
        missing.remove("price");

        var opened = openWith(missing);

        assertThat(opened.price()).isEqualTo(LlmPriceSnapshot.unpricedInstance());
    }
}
