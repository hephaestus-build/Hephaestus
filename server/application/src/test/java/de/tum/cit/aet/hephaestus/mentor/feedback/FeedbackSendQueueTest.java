package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandSettlement;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class FeedbackSendQueueTest {

    private final AgentActions actions = mock(AgentActions.class);
    private final WorkCopyGenerationRepository generations = mock(WorkCopyGenerationRepository.class);
    private final FeedbackSendQueue queue = new FeedbackSendQueue(
            actions,
            new ObjectMapper(),
            mock(FeedbackRepository.class),
            mock(FeedbackCopyRepository.class),
            mock(FeedbackVisibilityService.class),
            mock(ConfigAuditPort.class),
            Optional.empty(),
            mock(WorkDeliveryTarget.class),
            mock(FeedbackBasisRepository.class),
            generations,
            new StaticListableBeanFactory().getBeanProvider(CardCommandSettlement.class));

    @BeforeEach
    void everyLaneHasALaterSend() {
        when(generations.superseded(anyLong(), any(), anyInt())).thenReturn(true);
    }

    @Test
    void shouldCountASendAsOvertakenOnlyByALaterGenerationOfItsOwnLane() {
        assertThat(queue.overtaken(1, send(lane(), false))).isTrue();

        when(generations.superseded(1, "lane", 3)).thenReturn(false);
        assertThat(queue.overtaken(1, send(lane(), false))).isFalse();
    }

    @Test
    void shouldNeverCountASendAsOvertakenOnceAWriteStarted() {
        assertThat(queue.overtaken(1, send(lane(), true))).isFalse();

        var send = send(lane(), false);
        when(actions.writeStarted(1, send)).thenReturn(true);
        assertThat(queue.overtaken(1, send)).isFalse();
    }

    @Test
    void shouldNotCountASendWithoutALaneAsOvertaken() {
        assertThat(queue.overtaken(1, send(JsonNodeFactory.instance.objectNode(), false)))
                .isFalse();
    }

    private static ObjectNode lane() {
        return JsonNodeFactory.instance.objectNode().put("copyLane", "lane").put("copyGeneration", 3);
    }

    private static ActionAttempt send(ObjectNode payload, boolean writeStarted) {
        return new ActionAttempt(
                UUID.randomUUID(),
                1L,
                ActionKind.DELIVER_FEEDBACK,
                "feedback:" + UUID.randomUUID() + ":1:POST",
                "v0:key",
                payload,
                1,
                1,
                writeStarted,
                null,
                proof -> proof.getAsBoolean(),
                null);
    }
}
