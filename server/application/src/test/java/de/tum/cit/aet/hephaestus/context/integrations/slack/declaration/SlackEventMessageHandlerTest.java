package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackConversationDmMessageHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackConversationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.events.SlackChannelJoinNoticeHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.events.SlackMemberJoinedChannelEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeOpenedEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackQuestions;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SlackEventMessageHandlerTest extends BaseUnitTest {
    private static void handle(EventHandler handler, ProviderEvent event) {
        TestEventAttempt.handleIn(
                42L,
                1L,
                handler,
                JsonMapper.shared().readTree(event.payload()),
                TestEventAttempt.receivedAt(event.receivedAt()));
    }

    @Mock
    private SlackConversationService conversationService;

    @Mock
    private SlackAppHomeService appHomeService;

    @Mock
    private SlackChannelJoinNoticeHandler joinNoticeHandler;

    @Mock
    private SlackQuestions questions;

    private SlackConversationDmMessageHandler dmHandler;
    private SlackAppHomeOpenedEventHandler appHomeHandler;
    private SlackMemberJoinedChannelEventHandler joinHandler;

    @BeforeEach
    void setUp() {
        dmHandler = new SlackConversationDmMessageHandler(
                conversationService,
                mock(StoredEvents.class),
                JsonMapper.builder().build(),
                questions);
        appHomeHandler = new SlackAppHomeOpenedEventHandler(appHomeService);
        joinHandler = new SlackMemberJoinedChannelEventHandler(joinNoticeHandler);
    }

    @Test
    void dmMessageRoutesToConversationService() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\",\"thread_ts\":\"100.1\"}}"));

        verify(conversationService)
                .handleDm(
                        eq(new Receiver(42L, 1L)),
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("help", "100.2", "100.1")),
                        any());
    }

    @Test
    void shouldReportAFileOnAMinimizedQuestionWithoutReceivingTheFile() {
        handle(dmHandler, ProviderEvents.event("slack.T1.U1.message_im", """
            {"team_id":"T1","event":{"type":"message","channel_type":"im","channel":"D1","user":"U1",
             "ts":"100.2","text":"help","has_files":true}}
            """));
        verify(conversationService)
                .handleDm(
                        eq(new Receiver(42L, 1L)),
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("help", "100.2", "100.2", true)),
                        any());
    }

    @Test
    void dmMessageWithoutThreadTsFallsBackToMessageTs() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService)
                .handleDm(
                        eq(new Receiver(42L, 1L)),
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("help", "100.2", "100.2")),
                        any());
    }

    @Test
    void dmMessageFallsBackToAuthorizationTeamId() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"authorizations\":[{\"team_id\":\"T1\"}],\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService)
                .handleDm(
                        eq(new Receiver(42L, 1L)),
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("help", "100.2", "100.2")),
                        any());
    }

    @Test
    void botDmIsIgnored() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"bot_id\":\"B1\",\"text\":\"help\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void channelMessagesNeverRouteToConversationDm() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"user\":\"U1\",\"text\":\"hello\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void appHomeOpenedRendersHomeOnlyForHomeTab() {
        handle(
                appHomeHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"home\",\"user\":\"U1\"}}"));

        verify(appHomeService).onHomeOpened(42L, "T1", "U1");
    }

    @Test
    void shouldIgnoreTheMessagesTabWhenTheDeveloperOpensIt() {
        handle(
                appHomeHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"messages\",\"user\":\"U1\",\"channel\":\"D1\"}}"));

        verify(appHomeService, never()).onHomeOpened(eq(42L), anyString(), anyString());
    }

    @Test
    void shouldRouteAnEditOfTheDevelopersDmWhenSlackReportsMessageChanged() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"new"
                                + " words\",\"ts\":\"100.2\",\"edited\":{\"user\":\"U1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService)
                .replyAfterEdit(
                        eq(new Receiver(42L, 1L)),
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.EditedMessage("new words", "100.2", "100.9")),
                        any());
    }

    @Test
    void shouldIgnoreMessageChangedWhenOnlyTheThreadSummaryChanged() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"same\",\"ts\":\"100.2\",\"reply_count\":1}}}"));

        verify(conversationService, never()).replyAfterEdit(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldIgnoreMessageChangedWhenTheAppChangedItsOwnMessage() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"bot_id\":\"B1\",\"text\":\"streamed\",\"ts\":\"100.3\",\"edited\":{\"user\":\"B1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService, never()).replyAfterEdit(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRouteADeletionOfTheDevelopersDmWhenSlackReportsMessageDeleted() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_deleted\",\"channel_type\":\"im\",\"channel\":\"D1\",\"deleted_ts\":\"100.2\",\"previous_message\":{\"user\":\"U1\",\"text\":\"old\",\"ts\":\"100.2\"}}}"));

        verify(conversationService)
                .handleDelete(eq(new Receiver(42L, 1L)), eq("T1"), eq("D1"), eq("U1"), eq("100.2"), any());
        verify(questions, never()).direct(any(), any(), any(), any());
    }

    @Test
    void shouldIgnoreBotMessageSubtypesWhenTheyArriveAsDms() {
        handle(
                dmHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"bot_message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"bot_id\":\"B1\",\"text\":\"hi\",\"ts\":\"100.4\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void memberJoinedRoutesToJustInTimeNotice() {
        handle(
                joinHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        verify(joinNoticeHandler)
                .onMemberJoined(eq(new Receiver(42L, 1L)), eq("T1"), any(JsonNode.class), eq(true), any());
    }

    @Test
    void staleMemberJoinedReplaySuppressesTheNoticeButStillRegisters() {
        handle(
                joinHandler,
                ProviderEvents.event(
                        "slack.T1.C1.event",
                        "{\"team_id\":\"T1\",\"event_time\":1,\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        // The durable bot-self-join registration must survive a stale redelivery; only the
        // time-sensitive ephemeral notice is suppressed (noticeAllowed = false).
        verify(joinNoticeHandler)
                .onMemberJoined(eq(new Receiver(42L, 1L)), eq("T1"), any(JsonNode.class), eq(false), any());
    }
}
