package de.tum.cit.aet.hephaestus.delivery.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** An action that an earlier release queued must stay the action that this release finds and runs. */
class SlackReplyDeleteQueueTest extends BaseUnitTest {
    private static final UUID REQUEST = UUID.fromString("0b1c2d3e-0000-4000-8000-000000000001");
    private static final UUID REPLY = UUID.fromString("0b1c2d3e-0000-4000-8000-000000000002");

    @Test
    void shouldQueueOneDeleteUnderTheKeyTheErasureReads() {
        var actions = mock(AgentActions.class);
        new SlackReplyDeleteQueue(actions, JsonMapper.builder().build()).enqueue(REQUEST, REPLY, 7L);

        var queued = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions).enqueue(queued.capture());
        assertThat(queued.getValue())
                .isEqualTo(ActionRequest.keyedByIdempotency(
                        ActionKind.SLACK_REPLY_DELETE,
                        7L,
                        "slack-reply-delete:" + REQUEST + ":" + REPLY,
                        "erasure-reply:" + REPLY,
                        JsonMapper.builder().build().readTree("{\"reply\":\"" + REPLY + "\"}"),
                        new ActionRequest.Options(null, 1_000, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }
}
