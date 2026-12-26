package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelJoinNoticeHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SlackEventMessageHandlerTest extends BaseUnitTest {

    @Mock
    private SlackConversationService conversationService;

    @Mock
    private SlackAppHomeService appHomeService;

    @Mock
    private SlackChannelJoinNoticeHandler joinNoticeHandler;

    private SlackConversationDmMessageHandler dmHandler;
    private SlackAppHomeOpenedEventHandler appHomeHandler;
    private SlackMemberJoinedChannelEventHandler joinHandler;

    @BeforeEach
    void setUp() {
        dmHandler = new SlackConversationDmMessageHandler(
                conversationService,
                mock(StoredEvents.class),
                JsonMapper.builder().build());
        appHomeHandler = new SlackAppHomeOpenedEventHandler(appHomeService);
        joinHandler = new SlackMemberJoinedChannelEventHandler(joinNoticeHandler);
    }

    @Test
    void dmMessageRoutesToConversationService() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\",\"thread_ts\":\"100.1\"}}"));

        verify(conversationService)
                .handleDm(
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("help", "100.2", "100.1")),
                        any());
    }

    @Test
    void dmMessageWithoutThreadTsFallsBackToMessageTs() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService)
                .handleDm(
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
                inbox(
                        "{\"authorizations\":[{\"team_id\":\"T1\"}],\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService)
                .handleDm(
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
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"bot_id\":\"B1\",\"text\":\"help\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"What did I miss?", ""})
    void shouldRouteADmThatHasAFileWithOrWithoutText(String text) {
        handle(dmHandler, inbox(dmWithFile("\"user\":\"U1\"", text)));

        verify(conversationService)
                .handleDm(
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage(text, "100.2", "100.2", true)),
                        any());
    }

    /** Slack can leave the list of files out. The subtype still says that the message has one. */
    @Test
    void shouldRouteADmThatHasAFileWhenSlackDoesNotListIt() {
        handle(dmHandler, inbox(dmWithFile("\"user\":\"U1\"", "").replace("\"files\":[{\"id\":\"F1\"}],", "")));

        verify(conversationService)
                .handleDm(
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.DirectMessage("", "100.2", "100.2", true)),
                        any());
    }

    @Test
    void shouldIgnoreADmThatHasAFileWhenABotSentIt() {
        handle(dmHandler, inbox(dmWithFile("\"user\":\"U1\",\"bot_id\":\"B1\"", "A report")));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any());
    }

    private static String dmWithFile(String sender, String text) {
        return "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"file_share\",\"channel_type\":\"im\",\"channel\":\"D1\","
                + sender + ",\"text\":\"" + text + "\",\"files\":[{\"id\":\"F1\"}],\"ts\":\"100.2\"}}";
    }

    @Test
    void channelMessagesNeverRouteToConversationDm() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"user\":\"U1\",\"text\":\"hello\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any());
    }

    @Test
    void appHomeOpenedRendersHomeOnlyForHomeTab() {
        handle(
                appHomeHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"home\",\"user\":\"U1\"}}"));

        verify(appHomeService).onHomeOpened("T1", "U1");
    }

    @Test
    void shouldIgnoreTheMessagesTabWhenTheDeveloperOpensIt() {
        handle(
                appHomeHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"messages\",\"user\":\"U1\",\"channel\":\"D1\"}}"));

        verify(appHomeService, never()).onHomeOpened(anyString(), anyString());
    }

    @Test
    void shouldRouteAnEditOfTheDevelopersDmWhenSlackReportsMessageChanged() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"new words\",\"ts\":\"100.2\",\"edited\":{\"user\":\"U1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService)
                .replyAfterEdit(
                        eq("T1"),
                        eq("D1"),
                        eq("U1"),
                        eq(new SlackConversationService.EditedMessage("new words", "100.2", "100.9")),
                        any());
        verify(conversationService).handleEdit(eq("T1"), eq("D1"), eq("U1"), eq("100.2"), eq("new words"), any());
    }

    @Test
    void shouldIgnoreMessageChangedWhenOnlyTheThreadSummaryChanged() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"same\",\"ts\":\"100.2\",\"reply_count\":1}}}"));

        verify(conversationService, never()).handleEdit(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldIgnoreMessageChangedWhenTheAppChangedItsOwnMessage() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"bot_id\":\"B1\",\"text\":\"streamed\",\"ts\":\"100.3\",\"edited\":{\"user\":\"B1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService, never()).handleEdit(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRouteADeletionOfTheDevelopersDmWhenSlackReportsMessageDeleted() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_deleted\",\"channel_type\":\"im\",\"channel\":\"D1\",\"deleted_ts\":\"100.2\",\"previous_message\":{\"user\":\"U1\",\"text\":\"old\",\"ts\":\"100.2\"}}}"));

        verify(conversationService).handleDelete(eq("T1"), eq("D1"), eq("U1"), eq("100.2"), any());
    }

    @Test
    void shouldIgnoreBotMessageSubtypesWhenTheyArriveAsDms() {
        handle(
                dmHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"bot_message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"bot_id\":\"B1\",\"text\":\"hi\",\"ts\":\"100.4\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any());
    }

    @Test
    void memberJoinedRoutesToJustInTimeNotice() {
        handle(
                joinHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        verify(joinNoticeHandler).onMemberJoined(eq("T1"), any(JsonNode.class), eq(true), any());
    }

    @Test
    void staleMemberJoinedReplaySuppressesTheNoticeButStillRegisters() {
        handle(
                joinHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event_time\":1,\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        // The durable bot-self-join registration must survive a stale redelivery; only the
        // time-sensitive ephemeral notice is suppressed (noticeAllowed = false).
        verify(joinNoticeHandler).onMemberJoined(eq("T1"), any(JsonNode.class), eq(false), any());
    }

    private static ProviderEvent inbox(String body) {
        return ProviderEvents.event("slack.T1.C1.event", body);
    }
}
