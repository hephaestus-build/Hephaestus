package de.tum.cit.aet.hephaestus.context.sync.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedJson;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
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
        when(proof.content()).thenReturn(content);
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
                assertThat(WorkReadTarget.connectionId(1L)).isEqualTo(3L);
            }
        };
        handler.configureEventHandling(mapper, mock(TransactionTemplate.class));
        var event = new Event("example", "opened", 1L, Instant.EPOCH, content, proof, 3L);
        assertThat(handler.handle(event, EventSteps.untracked())).isEqualTo(new Answer.Done());
        assertThat(WorkReadTarget.connectionId(1L)).isNull();
        verify(mapper).treeToValue(tree, Payload.class);
        var other = new Event("example", "opened", 1L, Instant.EPOCH, "{}", proof, null);
        assertThat(handler.handle(other, EventSteps.untracked())).isEqualTo(new Answer.Skipped());
        verifyNoMoreInteractions(mapper);
    }
}
