package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionCheck;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
    private static final String NOTICE_KEY = DeliveryKeys.key(Kind.NOTIFY, WORKSPACE, "slack:T1:D1:100.1", DM);
    private static final String CONSENT_KEY = DeliveryKeys.key(Kind.CHANNEL, WORKSPACE, TEAM, CHANNEL, "consent:5");

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Mock
    private SlackMessageService client;

    private SlackMessageAdapter notices;
    private SlackMessageAdapter consent;
    private SlackMessageAdapter removals;
    private final MessageTeams teams = mock(MessageTeams.class);

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("slack", client));
        var slack = beans.getBeanProvider(SlackMessageService.class);
        var content = new SlackMessageContent(
                mock(SlackNoticeContent.class),
                slack,
                mock(SlackReplyRemovals.class),
                mapper,
                mock(Workspaces.class),
                EgressGuards.of(() -> true),
                mock(SlackReplyRemoval.class),
                mock(SlackChannelActivation.class),
                List.of(MentoringSwitchFixtures.allOn()),
                teams);
        notices = content.adapter(SlackMessageAdapter.NOTICE);
        consent = content.adapter(SlackMessageAdapter.CONSENT);
        removals = content.adapter(SlackMessageAdapter.REMOVE);
    }

    @AfterEach
    void checkDidNotPost() {
        verify(client, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldHoldWhatItSaysButNoRemovalWhileTheConnectionIsPaused() {
        when(teams.paused(42L)).thenReturn(true);

        assertThat(notices.toolPaused(42L, mapper.createObjectNode())).isTrue();
        assertThat(consent.toolPaused(42L, mapper.createObjectNode())).isTrue();
        assertThat(removals.toolPaused(42L, mapper.createObjectNode())).isFalse();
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
                new SlackNotice(DM, null, "110.1", "Not available", false).answering(SOURCE_TS),
                new PersonIdentity(7L, "U1", TEAM));
        assertThat(notices.check(held(edited, 110, offset))).isEqualTo(missing(offset));
    }

    /** An answer can be on a page that was not read, so it waits. */
    @Test
    void shouldKeepANoticePendingWhenTheHistoryHasMorePages() {
        history(DM, null).thenReturn(new SlackMessageService.Matches(List.of(), true));

        assertThat(notices.check(notice(null))).isEqualTo(new CheckResult.Unknown());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ratelimited", "no_active_slack_connection"})
    void shouldKeepANoticePendingWhenSlackCannotBeRead(String error) {
        history(DM, null).thenThrow(new SlackSendException(WORKSPACE, DM, error));

        assertThat(notices.check(notice(null))).isEqualTo(new CheckResult.Unknown());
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
