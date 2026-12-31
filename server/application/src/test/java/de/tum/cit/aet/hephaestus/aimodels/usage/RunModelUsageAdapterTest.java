package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A turn reads what the model calls of its attempt cost from the ledger. */
class RunModelUsageAdapterTest extends BaseUnitTest {

    @Mock
    private LlmUsageEventRepository events;

    private RunModelUsageAdapter usage;

    @BeforeEach
    void setUp() {
        usage = new RunModelUsageAdapter(events);
    }

    @Test
    void shouldReadATurnAttemptsCostFromItsConversationTurnRows() {
        UUID turnId = UUID.randomUUID();
        when(events.sumAttemptCost(7L, "CONVERSATION_TURN", turnId, 3)).thenReturn(new BigDecimal("0.004200"));

        assertThat(usage.turnAttemptCost(7L, turnId, 3)).isEqualByComparingTo("0.0042");
    }

    @Test
    void shouldReadNoCostWhenTheLedgerHasNone() {
        UUID turnId = UUID.randomUUID();
        when(events.sumAttemptCost(7L, "CONVERSATION_TURN", turnId, 1)).thenReturn(null);

        assertThat(usage.turnAttemptCost(7L, turnId, 1)).isNull();
    }
}
