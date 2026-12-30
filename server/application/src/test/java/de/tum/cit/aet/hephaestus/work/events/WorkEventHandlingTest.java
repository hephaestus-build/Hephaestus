package de.tum.cit.aet.hephaestus.work.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedJson;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class WorkEventHandlingTest extends BaseUnitTest {
    private record Payload(long id) {}

    @Test
    void bindsFromTheVerifiedTreeWithoutParsingTheTextAgain() {
        var proof = mock(VerifiedJson.class);
        var mapper = mock(ObjectMapper.class);
        var content = "{\"id\":7}";
        var tree = new ObjectMapper().readTree(content);
        when(proof.payload()).thenReturn(tree);
        when(mapper.treeToValue(tree, Payload.class)).thenReturn(new Payload(7));
        var handler = new WorkEventHandling<Payload>() {
            @Override
            public String tool() {
                return "example";
            }

            @Override
            public String eventName() {
                return "opened";
            }

            @Override
            protected Class<Payload> payloadType() {
                return Payload.class;
            }

            @Override
            protected void handlePayload(Event delivery, Payload payload, EventSteps steps) {
                assertThat(payload.id()).isEqualTo(7);
            }
        };
        handler.configureEventHandling(mapper, mock(TransactionTemplate.class));
        var event = new Event("example", "opened", 1L, Instant.EPOCH, content, proof, null);
        assertThat(handler.handle(event, EventSteps.untracked())).isEqualTo(new Answer.Done());
        verify(mapper).treeToValue(tree, Payload.class);
        verifyNoMoreInteractions(mapper);
    }
}
