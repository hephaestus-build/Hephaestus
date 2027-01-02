package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageTeam;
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
import de.tum.cit.aet.hephaestus.context.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionCheck;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackRefusal;
import de.tum.cit.aet.hephaestus.context.actions.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackNoticeDeliveryTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final String CHANNEL = "D9";
    private static final UUID ACTION = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Workspaces workspaces = WorkspaceSummaryFixtures.active(WORKSPACE);

    @Mock
    private SlackMessageService client;

    @Mock
    private MessageTeams connections;

    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();
    private final MentoringPermission permission = MentoringSwitchFixtures.allOn();
    private SlackMessageContent content;
    private SlackMessageAdapter adapter;

    @BeforeEach
    void setUp() {
        beans.addBean("slack", client);
        content = new SlackMessageContent(
                new SlackNoticeContent(connections, beans.getBeanProvider(SlackOnboardingService.class)),
                beans.getBeanProvider(SlackMessageService.class),
                mock(SlackReplyRemovals.class),
                mapper,
                workspaces,
                EgressGuards.open(),
                mock(SlackReplyRemoval.class),
                mock(SlackChannelActivation.class),
                List.of(permission),
                connections);
        adapter = content.adapter(SlackMessageAdapter.NOTICE);
    }

    private void connected() {
        when(connections.findActive(WORKSPACE)).thenReturn(Optional.of(messageTeam("T1", null)));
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
        return attempt(started, false, fence, new SlackNotice(CHANNEL, null, "100.1", "Not available", false));
    }

    /** An attempt at the notice that an edit of the message asks for again. */
    private ActionAttempt repeated(boolean started) {
        return attempt(
                started,
                !started,
                true,
                new SlackNotice(CHANNEL, null, "100.5", "Not available", false).answering("100.1"));
    }

    private ActionAttempt attempt(boolean started, boolean lookFirst, boolean fence, SlackNotice notice) {
        return new ActionAttempt(
                ACTION,
                WORKSPACE,
                SlackMessageAdapter.NOTICE,
                "slack_notice:42:T1:D9:100.1",
                deliveryKey(),
                mapper.valueToTree(notice),
                started ? 2 : 1,
                started ? 2L : 1L,
                started,
                lookFirst,
                null,
                proof -> fence && proof.getAsBoolean(),
                new PersonIdentity(7L, "U1", "T1"));
    }

    @Test
    void shouldHoldBackANoticeWhilePrivateConversationsAreOffAndAfterTheyWere() {
        var notice = new SlackNotice(CHANNEL, null, "100.1", "Not available", false);
        when(permission.hold(new SendPermission.Message(WORKSPACE, 5L, true, false)))
                .thenReturn(new SendPermission.Answer(null, 2))
                .thenReturn(new SendPermission.Answer(SendPermission.Off.CONNECTION, 2))
                .thenReturn(new SendPermission.Answer(null, 3))
                .thenReturn(new SendPermission.Answer(null, 3));

        var decided = notice.permitted(new SlackNotice.Permit(5L, 2L));
        assertThat(off(decided)).isNull();
        assertThat(off(decided)).isEqualTo(ActionStopReason.OFF_FOR_CONNECTION);
        assertThat(off(decided)).as("on again").isEqualTo(ActionStopReason.OFF_MEANWHILE);
        assertThat(off(notice.permitted(new SlackNotice.Permit(5L, null))))
                .as("decided while off")
                .isEqualTo(ActionStopReason.OFF_MEANWHILE);
    }

    @Test
    void shouldSendTheReplyThatPointsToHumanHelpWhateverTheSwitchesSay() {
        when(permission.hold(any())).thenReturn(new SendPermission.Answer(SendPermission.Off.ORGANIZATION, 1));

        assertThat(off(new SlackNotice(CHANNEL, null, "100.1", "Help", false).sentAlways()))
                .isNull();
    }

    private @Nullable ActionStopReason off(SlackNotice notice) {
        return content.switchedOff(SlackMessageAdapter.NOTICE, WORKSPACE, mapper.valueToTree(notice));
    }

    @Test
    void shouldPostOneNoticeWithItsOwnReadbackMarker() {
        connected();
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
        connected();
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
        connected();
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), true));

        assertThat(adapter.execute(attempt(true, true))).isInstanceOf(ActionResult.Reread.class);
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    @Test
    void shouldNotPostAgainWhenCompleteReadbackFindsNoNotice() {
        connected();
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.execute(attempt(true, true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    /** Only an HTTP 429 names a wait. Slack also refuses for a time in the body of an HTTP 200 answer. */
    @ParameterizedTest
    @CsvSource({"ratelimited,120000,PT2M", "ratelimited,-1,PT1M", "rate_limited,-1,PT1M", "team_added_to_org,-1,PT1M"})
    void shouldPostAfterTheWaitWithoutSpendingAnAttemptWhenSlackTakesNoPostForNow(
            String code, long retryAfterMillis, Duration wait) {
        connected();
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WORKSPACE, CHANNEL, code, retryAfterMillis);
                }))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(CHANNEL, "101.0")));

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.NotWritten(wait));
        assertThat(adapter.execute(attempt(false, true))).isInstanceOf(ActionResult.Done.class);
    }

    /** The record holds only what an operator needs: no text of the notice, no channel, no free text of Slack. */
    @ParameterizedTest
    @CsvSource({"channel_not_found, channel_not_found", "No channel D9 here, other"})
    void shouldRecordTheErrorWhenSlackRefusesThePostForGood(String error, String recorded) {
        connected();
        when(client.postAdmitted(eq(WORKSPACE), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(WORKSPACE, CHANNEL, error);
        }));

        try (var logs = new LogCapture(SlackRefusal.class)) {
            assertThat(adapter.execute(attempt(false, true)))
                    .isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
            assertThat(logs.events("slack.write.refused"))
                    .containsExactly(Map.of(
                            "event.name",
                            "slack.write.refused",
                            "action.id",
                            ACTION.toString(),
                            "action.kind",
                            "SLACK_NOTICE",
                            "workspace.id",
                            String.valueOf(WORKSPACE),
                            "slack.error",
                            recorded));
        }
    }

    @Test
    void shouldEndARepeatedNoticeThatTheLookFindsWithoutPostingIt() {
        connected();
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(2)))
                .thenAnswer(invocation -> {
                    Predicate<Message> match = invocation.getArgument(4);
                    assertThat(match.test(message(noticeMetadata()))).isTrue();
                    return new SlackMessageService.Matches(List.of("101.0"), true);
                });

        assertThat(adapter.execute(repeated(false)))
                .isEqualTo(
                        new ActionResult.Done("{\"channelId\":\"D9\",\"ts\":\"101.0\",\"recipient\":null}", "101.0"));
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    /** A reader needs the notice more than they need it only once, so a look without an answer holds nothing back. */
    @ParameterizedTest
    @ValueSource(strings = {"absent", "more", "ratelimited", "channel_not_found", "transport_failure"})
    void shouldPostARepeatedNoticeInTheAttemptWhoseLookDoesNotFindIt(String look) {
        connected();
        var read = when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(2)));
        switch (look) {
            case "absent", "more" -> read.thenReturn(new SlackMessageService.Matches(List.of(), "more".equals(look)));
            default -> read.thenThrow(new SlackSendException(WORKSPACE, CHANNEL, look, 120_000));
        }
        when(client.postAdmitted(eq(WORKSPACE), any(), any()))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(CHANNEL, "102.0")));

        assertThat(adapter.execute(repeated(false))).isInstanceOf(ActionResult.Done.class);
        verify(client, times(1)).postAdmitted(eq(WORKSPACE), any(), any());
    }

    @Test
    void shouldNotPostARepeatedNoticeAgainAfterItsOwnUnclearWrite() {
        connected();
        when(client.isConnected(WORKSPACE)).thenReturn(true);
        // The look starts at the message, where the earlier notice can be. The readback of its own post starts at the
        // edit.
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.1"), any(), eq(2)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(client.readWorkspaceMessages(eq(WORKSPACE), eq(CHANNEL), any(), eq("100.5"), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(client.postAdmitted(eq(WORKSPACE), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(WORKSPACE, CHANNEL, "transport_failure");
        }));

        assertThat(adapter.execute(repeated(false))).isInstanceOf(ActionResult.Reread.class);
        assertThat(adapter.execute(repeated(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(client, times(1)).postAdmitted(eq(WORKSPACE), any(), any());
    }

    /** The barrier must see the earlier notice too, or it sends the repeated one a second time. */
    @Test
    void shouldFindTheEarlierNoticeWhenARepeatedNoticeIsCheckedAfterARestore() {
        var attempt = repeated(false);
        when(client.readOwnMessages(
                        argThat(history -> history.workspaceId() == WORKSPACE
                                && history.team().equals("T1")
                                && history.channel().equals(CHANNEL)
                                && history.oldest().equals("100.1")),
                        eq(ConnectionPurpose.RESTORE_READBACK),
                        any()))
                .thenReturn(new SlackMessageService.Matches(List.of("101.0"), false));

        assertThat(adapter.check(new ActionCheck(
                        ACTION,
                        WORKSPACE,
                        SlackMessageAdapter.NOTICE,
                        attempt.idempotencyKey(),
                        attempt.deliveryKey(),
                        attempt.payload(),
                        null,
                        attempt.nativeRecipient(),
                        Instant.EPOCH,
                        false)))
                .isInstanceOf(CheckResult.Found.class);
    }

    @Test
    void shouldHonorTheWriteFence() {
        connected();
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new AssertionError("Slack received a post after admission refused");
                }));

        assertThat(adapter.execute(attempt(false, false))).isInstanceOf(ActionResult.Abandoned.class);
    }

    @Test
    void shouldCancelBeforeWritingWhenRestoreHoldIsEngaged() {
        connected();
        when(client.postAdmitted(eq(WORKSPACE), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WORKSPACE, CHANNEL, "restore_hold");
                }));

        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
    }

    @Test
    void shouldNotClaimAbsenceWhenTheConnectionEndsAfterAnUnknownWrite() {
        connected();
        when(client.isConnected(WORKSPACE)).thenReturn(false);

        assertThat(adapter.execute(attempt(true, true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldRefuseANoticeFromThePreviousSlackTeamAfterReconnect() {
        when(connections.findActive(WORKSPACE)).thenReturn(Optional.of(messageTeam("T_REPLACEMENT", null)));
        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE));
        verify(client, never()).postAdmitted(any(Long.class), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"true, RECIPIENT_UNAVAILABLE", "false, WORKSPACE_INACTIVE"})
    void shouldSayWhetherTheConnectionOrTheWorkspaceKeptTheNotice(boolean active, ActionStopReason reason) {
        connected();
        if (!active) WorkspaceSummaryFixtures.suspend(workspaces, WORKSPACE);
        when(client.postAdmitted(eq(WORKSPACE), any(), any()))
                .thenThrow(new SlackSendException(WORKSPACE, CHANNEL, "no_active_slack_connection"));

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Cancelled(reason));
    }
}
