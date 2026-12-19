package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.integration.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackNoticeAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final String CHANNEL = "D9";
    private static final UUID ACTION = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Mock
    private SlackMessageService client;

    @Mock
    private ConnectionService connections;

    private SlackNoticeAdapter adapter;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("slack", client));
        var posts = new SlackPostAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                mock(ConversationSlackReplies.class),
                mock(ConversationSlackMessages.class),
                mock(ConversationTurnCompletion.class),
                mock(ModelLinkHosts.class),
                mapper,
                mock(WorkspaceSummaryQuery.class),
                new OutboundEgressGuard(() -> false, () -> false));
        adapter =
                new SlackNoticeAdapter(posts, beans.getBeanProvider(SlackOnboardingService.class), connections, mapper);
        when(connections.findSlackConfig(WORKSPACE))
                .thenReturn(Optional.of(new ConnectionConfig.SlackConfig("T1", "Slack", null, Set.of())));
    }

    private static Message message(Message.Metadata metadata) {
        var message = new Message();
        message.setMetadata(metadata);
        return message;
    }

    private static Message.Metadata noticeMetadata() {
        return new Message.Metadata("hephaestus_delivery", Map.of("v", 1, "kind", "notify", "key", deliveryKey()));
    }

    private static String deliveryKey() {
        return DeliveryKeys.key(Kind.NOTIFY, WORKSPACE, "slack:T1:D9:100.1", CHANNEL);
    }

    private ActionAttempt attempt(boolean started, boolean fence) {
        return new ActionAttempt(
                ACTION,
                WORKSPACE,
                ActionKind.SLACK_NOTICE,
                "slack_notice:42:T1:D9:100.1",
                deliveryKey(),
                mapper.valueToTree(new SlackNotice(CHANNEL, null, "100.1", "Not available", false)),
                started ? 2 : 1,
                started ? 2L : 1L,
                started,
                null,
                proof -> fence && proof.getAsBoolean(),
                new PersonIdentity(7L, "U1", "T1"));
    }

    @Test
    void shouldPostOneNoticeWithItsOwnReadbackMarker() {
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(CHANNEL, "101.0")));

        var result = adapter.execute(attempt(false, true));

        assertThat(result).isInstanceOf(ActionResult.Done.class);
        verify(client)
                .postAdmitted(
                        eq(WORKSPACE),
                        eq(new SlackMessageService.Outgoing(
                                CHANNEL, null, List.of(), "Not available", noticeMetadata())),
                        any());
        var notice = message(noticeMetadata());
        assertThat(SlackConversationPosts.payload(notice))
                .hasValueSatisfying(payload -> assertThat(payload.covers()).isEmpty());
    }

    @Test
    void shouldRecoverAnUnknownWriteFromItsNoticeMetadataWithoutPostingAgain() {
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WORKSPACE, CHANNEL, "transport_failure");
                }));
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(1)))
                .thenAnswer(invocation -> {
                    Predicate<Message> match = invocation.getArgument(4);
                    var answer = message(SlackConversationPosts.metadata(
                            new SlackPayload(SlackKind.ANSWER, deliveryKey(), List.of("100.1"), null)));
                    var notice = message(noticeMetadata());
                    assertThat(match.test(answer)).isFalse();
                    assertThat(match.test(notice)).isTrue();
                    return new SlackMessageService.Matches(List.of("101.0"), false);
                });

        assertThat(adapter.execute(attempt(false, true))).isInstanceOf(ActionResult.Reread.class);
        assertThat(adapter.execute(attempt(true, true))).isInstanceOf(ActionResult.Done.class);
        verify(client, times(1))
                .postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any());
    }

    @Test
    void shouldKeepAnIncompleteReadbackUncertain() {
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), true));

        assertThat(adapter.execute(attempt(true, true))).isInstanceOf(ActionResult.Reread.class);
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    @Test
    void shouldNotPostAgainWhenCompleteReadbackFindsNoNotice() {
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.execute(attempt(true, true))).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    @Test
    void shouldRespectTheProviderRetryAfterWithoutSpendingAnAttempt() {
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WORKSPACE, CHANNEL, "ratelimited", 120_000);
                }));

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Defer(Duration.ofMinutes(2)));
    }

    @Test
    void shouldHonorTheWriteFence() {
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new AssertionError("Slack received a post after admission refused");
                }));

        assertThat(adapter.execute(attempt(false, false))).isInstanceOf(ActionResult.Abandoned.class);
    }

    @Test
    void shouldCancelBeforeWritingWhenSilentModeIsEngaged() {
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WORKSPACE, CHANNEL, "silent_mode_engaged");
                }));

        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
    }

    @Test
    void shouldNotClaimAbsenceWhenTheConnectionEndsAfterAnUnknownWrite() {
        when(client.isConnected(WORKSPACE)).thenReturn(false);

        assertThat(adapter.execute(attempt(true, true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldRefuseANoticeFromThePreviousSlackTeamAfterReconnect() {
        when(connections.findSlackConfig(WORKSPACE))
                .thenReturn(Optional.of(new ConnectionConfig.SlackConfig("T_REPLACEMENT", "Slack", null, Set.of())));
        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE));
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }
}
