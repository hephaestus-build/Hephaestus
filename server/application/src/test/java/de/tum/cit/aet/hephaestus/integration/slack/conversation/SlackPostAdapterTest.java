package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackPostAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final UUID ACTION = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");
    private final JsonMapper mapper = JsonMapper.builder().build();
    private SlackPostAdapter adapter;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("slack", mock(SlackMessageService.class)));
        var replies = mock(ConversationSlackReplies.class);
        when(replies.payload(any())).thenReturn(new ConversationSlackReplies.Payload(UUID.randomUUID(), null, null));
        adapter = new SlackPostAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                replies,
                mock(ConversationSlackMessages.class),
                mock(ConversationTurnCompletion.class),
                mock(ModelLinkHosts.class),
                mapper,
                mock(WorkspaceSummaryQuery.class),
                new OutboundEgressGuard(() -> false, () -> false));
    }

    private ActionAttempt attempt(boolean started) {
        return new ActionAttempt(
                ACTION,
                WORKSPACE,
                ActionKind.SLACK_POST,
                "slack_post:42:1",
                "v0:key",
                mapper.createObjectNode(),
                started ? 2 : 1,
                started ? 2L : 1L,
                started,
                null,
                proof -> false,
                new PersonIdentity(7L, "U1", "T1"));
    }

    @Test
    void shouldWithdrawARetiredDigestNoteThatNeverStartedAWrite() {
        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
    }

    @Test
    void shouldKeepARetiredDigestNoteUncertainWhenItsWriteStarted() {
        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }
}
