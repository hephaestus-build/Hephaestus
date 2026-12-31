package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackPostDeliveryTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final UUID ACTION = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");
    private final JsonMapper mapper = JsonMapper.builder().build();
    private SlackMessageAdapter adapter;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("slack", mock(SlackMessageService.class)));
        var replies = mock(ConversationSlackReplies.class);
        when(replies.payload(any()))
                .thenReturn(new ConversationSlackReplies.Payload(UUID.randomUUID(), null, null, null, null));
        adapter = new SlackMessageContent(
                        beans.getBeanProvider(SlackMessageService.class),
                        replies,
                        mock(ConversationSlackMessages.class),
                        new SlackMessageEnds(
                                mock(AgentActions.class),
                                mock(FeedbackCopyLocations.class),
                                mock(ConversationSlackMessages.class),
                                mock(ConversationTurnCompletion.class),
                                mapper),
                        mock(LinkHosts.class),
                        mapper,
                        mock(Workspaces.class),
                        EgressGuards.open(),
                        mock(SlackReplyRemoval.class),
                        beans.getBeanProvider(SlackOnboardingService.class),
                        mock(MessageTeams.class),
                        mock(SlackChannelActivation.class))
                .adapter(SlackMessageAdapter.POST);
    }

    private ActionAttempt attempt(boolean started) {
        return new ActionAttempt(
                ACTION,
                WORKSPACE,
                SlackMessageAdapter.POST,
                "slack_post:42:1",
                "v0:key",
                mapper.createObjectNode(),
                started ? 2 : 1,
                started ? 2L : 1L,
                started,
                false,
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
