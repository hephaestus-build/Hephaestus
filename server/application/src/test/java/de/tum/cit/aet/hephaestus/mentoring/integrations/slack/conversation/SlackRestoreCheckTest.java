package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.action.ActionCheck;
import de.tum.cit.aet.hephaestus.actions.action.ActionKind;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.CheckResult;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackRestoreCheckTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final String TEAM = "T1";
    private static final String DM = "D1";
    private static final String CHANNEL = "C1";
    private static final String SOURCE_TS = "100.1";
    private static final String FOUND_TS = "101.000300";
    private static final String REPLY_KEY = DeliveryKeys.key(Kind.SLACK, WORKSPACE, TEAM, DM, "slack:T1:D1:100.1");
    private static final String NOTICE_KEY = DeliveryKeys.key(Kind.NOTIFY, WORKSPACE, "slack:T1:D1:100.1", DM);
    private static final UUID QUESTION = UUID.randomUUID();
    private static final String CONSENT_KEY = DeliveryKeys.key(Kind.CHANNEL, WORKSPACE, TEAM, CHANNEL, "consent:5");

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Mock
    private SlackMessageService client;

    @Mock
    private ConversationSlackReplies replies;

    @Mock
    private ConversationSlackMessages messages;

    private SlackMessageAdapter posts;
    private SlackMessageAdapter notices;
    private SlackMessageAdapter consent;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("slack", client));
        var slack = beans.getBeanProvider(SlackMessageService.class);
        var content = new SlackMessageContent(
                slack,
                replies,
                messages,
                new SlackMessageEnds(
                        mock(AgentActions.class),
                        mock(FeedbackCopyLocations.class),
                        messages,
                        mock(ConversationTurnCompletion.class),
                        mapper),
                mock(LinkHosts.class),
                mapper,
                mock(Workspaces.class),
                EgressGuards.of(() -> true, () -> false),
                mock(SlackReplyRemoval.class),
                beans.getBeanProvider(SlackOnboardingService.class),
                mock(MessageTeams.class),
                mock(SlackChannelActivation.class));
        posts = content.adapter(SlackMessageAdapter.POST);
        notices = content.adapter(SlackMessageAdapter.NOTICE);
        consent = content.adapter(SlackMessageAdapter.CONSENT);
    }

    @AfterEach
    void checkDidNotPost() {
        verify(client, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldFindAReplyWhenHistoryHoldsItsDeliveryKey() {
        history(DM, null).thenAnswer(invocation -> {
            Predicate<Message> match = invocation.getArgument(2);
            assertThat(match.test(replyMarker(REPLY_KEY))).isTrue();
            assertThat(match.test(replyMarker(DeliveryKeys.key(Kind.SLACK, WORKSPACE, "another reply"))))
                    .isFalse();
            return new SlackMessageService.Matches(List.of(FOUND_TS), true);
        });

        assertThat(posts.check(
                        reply(new ConversationSlackReplies.ReplyRoute(TEAM, DM, null, SOURCE_TS, SlackKind.ANSWER))))
                .isEqualTo(foundReply(DM));
    }

    @Test
    void shouldReadTheRecordedThreadWhenTheReplyHasAPinnedRoute() {
        String thread = "95.1";
        history(CHANNEL, thread).thenReturn(new SlackMessageService.Matches(List.of(FOUND_TS), false));

        assertThat(posts.check(reply(
                        new ConversationSlackReplies.ReplyRoute(TEAM, CHANNEL, thread, SOURCE_TS, SlackKind.ANSWER))))
                .isEqualTo(foundReply(CHANNEL));
        verifyNoInteractions(messages);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void shouldAllowAnAbsentReplyOnlyForAQuestionFromTheHoldOrLater(int offset) {
        history(DM, null).thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(posts.check(held(reply(), 100, offset))).isEqualTo(missing(offset));
    }

    @Test
    void shouldStopAnAbsentReplyWhenItsSourceTimeIsUnknown() {
        when(client.readOwnMessages(any(), eq(ConnectionPurpose.RESTORE_READBACK), any()))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(posts.check(
                        reply(new ConversationSlackReplies.ReplyRoute(TEAM, DM, null, "invalid", SlackKind.ANSWER))))
                .isEqualTo(new CheckResult.Unprovable("SLACK_MESSAGE_NOT_FOUND"));
    }

    @Test
    void shouldKeepAReplyPendingWhenHistoryHasMorePages() {
        history(DM, null).thenReturn(new SlackMessageService.Matches(List.of(), true));

        assertThat(posts.check(reply())).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldKeepAReplyPendingWhenSlackCannotBeRead() {
        history(DM, null).thenThrow(new SlackSendException(WORKSPACE, DM, "ratelimited"));

        assertThat(posts.check(reply())).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldKeepAReplyPendingWhenItsSlackConnectionIsUnavailable() {
        history(DM, null).thenThrow(new SlackSendException(WORKSPACE, DM, "no_active_slack_connection"));

        assertThat(posts.check(reply())).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldKeepAReplyPendingWhenItHasNoRecordedRoute() {
        assertThat(posts.check(reply(null))).isEqualTo(new CheckResult.Unknown());

        verifyNoInteractions(client);
    }

    @Test
    void shouldFindANoticeWhenItsThreadHoldsItsOwnNoticeMarker() {
        String thread = "95.1";
        history(DM, thread).thenAnswer(invocation -> {
            Predicate<Message> match = invocation.getArgument(2);
            assertThat(match.test(message(SlackConversationPosts.noticeMetadata(NOTICE_KEY))))
                    .isTrue();
            assertThat(match.test(replyMarker(NOTICE_KEY))).isFalse();
            return new SlackMessageService.Matches(List.of(FOUND_TS), false);
        });

        assertThat(notices.check(notice(thread))).isEqualTo(found(DM));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void shouldUseTheEditTimeForANoticeEvenWhenTheHistoryStartsAtTheOriginalMessage(int offset) {
        history(DM, null).thenReturn(new SlackMessageService.Matches(List.of(), false));

        var edited = check(
                SlackMessageAdapter.NOTICE,
                "slack_notice:42:T1:D1:100.1:support",
                NOTICE_KEY,
                new SlackNotice(DM, null, "110.1", "Not available", false, SOURCE_TS),
                new PersonIdentity(7L, "U1", TEAM));
        assertThat(notices.check(held(edited, 110, offset))).isEqualTo(missing(offset));
    }

    @Test
    void shouldFindAConsentAnnouncementWithAMicrosecondReceiptWhenItsMarkerMatches() {
        history(CHANNEL, null).thenAnswer(invocation -> {
            Predicate<Message> match = invocation.getArgument(2);
            assertThat(match.test(consentNotice(NOTICE_KEY, "Another notice"))).isFalse();
            assertThat(match.test(consentNotice(CONSENT_KEY, SlackConsentBlocks.activationFallbackText())))
                    .isTrue();
            return new SlackMessageService.Matches(List.of(FOUND_TS), false);
        });

        assertThat(consent.check(consent())).isEqualTo(new CheckResult.Found("101000300"));
    }

    @Test
    void shouldNotEnableAChannelWhoseAnnouncementSaysThatEarlierHistoryIsNotRead() {
        history(CHANNEL, null).thenAnswer(invocation -> {
            Predicate<Message> match = invocation.getArgument(2);
            assertThat(match.test(consentNotice(CONSENT_KEY, "Hephaestus does not read earlier history.")))
                    .isTrue();
            return new SlackMessageService.Matches(List.of(FOUND_TS), false);
        });

        assertThat(consent.check(consent())).isEqualTo(new CheckResult.Unprovable(SlackMessageContent.NOTICE_OUTDATED));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void shouldUseTheFirstActivationTimeForAnAbsentAnnouncement(int offset) {
        history(CHANNEL, null).thenReturn(new SlackMessageService.Matches(List.of(), false));

        // The history starts 15 minutes before the first activation.
        assertThat(consent.check(held(consent(), 1000, offset))).isEqualTo(missing(offset));
    }

    private static CheckResult missing(int offset) {
        return offset > 0 ? new CheckResult.Unprovable("SLACK_MESSAGE_NOT_FOUND") : new CheckResult.Absent();
    }

    private static ActionCheck held(ActionCheck check, long seconds, int offset) {
        return new ActionCheck(
                check.id(),
                check.workspaceId(),
                check.kind(),
                check.idempotencyKey(),
                check.deliveryKey(),
                check.payload(),
                check.readbackRef(),
                check.nativeRecipient(),
                Instant.ofEpochSecond(seconds, 100_000_000).plusNanos(offset),
                check.mayHaveWritten());
    }

    @Test
    void shouldKeepAConsentAnnouncementPendingWhenItsTimestampIsInvalid() {
        history(CHANNEL, null).thenReturn(new SlackMessageService.Matches(List.of("invalid"), false));

        assertThat(consent.check(consent())).isEqualTo(new CheckResult.Unknown());
    }

    private OngoingStubbing<SlackMessageService.Matches> history(String channel, @Nullable String thread) {
        return when(client.readOwnMessages(
                eq(new SlackMessageService.History(WORKSPACE, TEAM, channel, thread, SOURCE_TS)),
                eq(ConnectionPurpose.RESTORE_READBACK),
                any()));
    }

    private static Message replyMarker(String key) {
        return message(
                SlackConversationPosts.metadata(new SlackPayload(SlackKind.ANSWER, key, List.of(SOURCE_TS), null)));
    }

    private static Message message(Message.Metadata metadata) {
        var message = new Message();
        message.setMetadata(metadata);
        return message;
    }

    private static Message consentNotice(String key, String text) {
        var message = message(SlackConversationPosts.noticeMetadata(key));
        message.setText(text);
        return message;
    }

    private CheckResult.Found found(String channel) {
        return new CheckResult.Found(
                mapper.writeValueAsString(new SlackMessageContent.Receipt(channel, FOUND_TS, null)));
    }

    private CheckResult.WithFollowUp foundReply(String channel) {
        return new CheckResult.WithFollowUp(
                found(channel), new SlackMessageContent.FoundReply(QUESTION, TEAM, channel));
    }

    private ActionCheck reply() {
        return reply(new ConversationSlackReplies.ReplyRoute(TEAM, DM, null, SOURCE_TS, SlackKind.ANSWER));
    }

    private ActionCheck reply(ConversationSlackReplies.@Nullable ReplyRoute route) {
        var payload = new ConversationSlackReplies.Payload(QUESTION, UUID.randomUUID(), route, null, null);
        var check =
                check(SlackMessageAdapter.POST, ConversationSlackReplies.replyKey(QUESTION), REPLY_KEY, payload, null);
        when(replies.payload(check.payload())).thenReturn(payload);
        return check;
    }

    private ActionCheck notice(@Nullable String thread) {
        return check(
                SlackMessageAdapter.NOTICE,
                "slack_notice:42:T1:D1:100.1",
                NOTICE_KEY,
                new SlackNotice(DM, thread, SOURCE_TS, "Not available", false),
                new PersonIdentity(7L, "U1", TEAM));
    }

    private ActionCheck consent() {
        return check(
                SlackMessageAdapter.CONSENT,
                SlackConsentAnnouncement.idempotencyKey(WORKSPACE, 5L),
                CONSENT_KEY,
                new SlackConsentAnnouncement(CHANNEL, TEAM, 11L, 5L, UUID.randomUUID(), SOURCE_TS, false, null),
                null);
    }

    private ActionCheck check(
            ActionKind kind, String key, String deliveryKey, Object payload, @Nullable PersonIdentity recipient) {
        return new ActionCheck(
                UUID.randomUUID(),
                WORKSPACE,
                kind,
                key,
                deliveryKey,
                mapper.valueToTree(payload),
                null,
                recipient,
                Instant.EPOCH,
                false);
    }
}
