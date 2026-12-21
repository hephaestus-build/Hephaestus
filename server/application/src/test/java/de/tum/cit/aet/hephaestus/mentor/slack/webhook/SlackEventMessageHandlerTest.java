package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelJoinNoticeHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackUninstallService;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SlackEventMessageHandlerTest extends BaseUnitTest {

    private final EventPayloadDeserializer deserializer =
            new EventPayloadDeserializer(JsonMapper.builder().build());

    @Mock
    private SlackConversationService conversationService;

    @Mock
    private SlackAppHomeService appHomeService;

    @Mock
    private SlackChannelJoinNoticeHandler joinNoticeHandler;

    @Mock
    private SlackUninstallService uninstallService;

    private SlackConversationDmMessageHandler dmHandler;
    private SlackAppHomeOpenedMessageHandler appHomeHandler;
    private SlackMemberJoinedChannelMessageHandler joinHandler;
    private SlackAppUninstalledMessageHandler appUninstalledHandler;
    private SlackTokensRevokedMessageHandler tokensRevokedHandler;

    @BeforeEach
    void setUp() {
        dmHandler = new SlackConversationDmMessageHandler(conversationService, deserializer);
        appHomeHandler = new SlackAppHomeOpenedMessageHandler(appHomeService, deserializer);
        joinHandler = new SlackMemberJoinedChannelMessageHandler(joinNoticeHandler, deserializer);
        appUninstalledHandler = new SlackAppUninstalledMessageHandler(uninstallService, deserializer);
        tokensRevokedHandler = new SlackTokensRevokedMessageHandler(uninstallService, deserializer);
    }

    @Test
    void dmMessageRoutesToConversationService() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\",\"thread_ts\":\"100.1\"}}"));

        verify(conversationService).handleDm("T1", "D1", "U1", "help", "100.2", "100.1");
    }

    @Test
    void dmMessageWithoutThreadTsFallsBackToMessageTs() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService).handleDm("T1", "D1", "U1", "help", "100.2", "100.2");
    }

    @Test
    void dmMessageFallsBackToAuthorizationTeamId() {
        dmHandler.onMessage(
                inbox(
                        "{\"authorizations\":[{\"team_id\":\"T1\"}],\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"text\":\"help\",\"ts\":\"100.2\"}}"));

        verify(conversationService).handleDm("T1", "D1", "U1", "help", "100.2", "100.2");
    }

    @Test
    void botDmIsIgnored() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\",\"bot_id\":\"B1\",\"text\":\"help\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void channelMessagesNeverRouteToConversationDm() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"user\":\"U1\",\"text\":\"hello\",\"ts\":\"100.1\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void appHomeOpenedRendersHomeOnlyForHomeTab() {
        appHomeHandler.onMessage(inbox(
                "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"home\",\"user\":\"U1\"}}"));

        verify(appHomeService).onHomeOpened("T1", "U1");
    }

    @Test
    void shouldIgnoreTheMessagesTabWhenTheDeveloperOpensIt() {
        appHomeHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"tab\":\"messages\",\"user\":\"U1\",\"channel\":\"D1\"}}"));

        verify(appHomeService, never()).onHomeOpened(anyString(), anyString());
    }

    @Test
    void shouldRouteAnEditOfTheDevelopersDmWhenSlackReportsMessageChanged() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"new words\",\"ts\":\"100.2\",\"edited\":{\"user\":\"U1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService).supportAfterEdit("T1", "D1", "U1", "100.9", "new words");
        verify(conversationService).handleEdit("T1", "D1", "U1", "100.2", "new words");
    }

    @Test
    void shouldIgnoreMessageChangedWhenOnlyTheThreadSummaryChanged() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"user\":\"U1\",\"text\":\"same\",\"ts\":\"100.2\",\"reply_count\":1}}}"));

        verify(conversationService, never()).handleEdit(any(), any(), any(), any(), any());
    }

    @Test
    void shouldIgnoreMessageChangedWhenTheAppChangedItsOwnMessage() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D1\",\"message\":{\"bot_id\":\"B1\",\"text\":\"streamed\",\"ts\":\"100.3\",\"edited\":{\"user\":\"B1\",\"ts\":\"100.9\"}}}}"));

        verify(conversationService, never()).handleEdit(any(), any(), any(), any(), any());
    }

    @Test
    void shouldRouteADeletionOfTheDevelopersDmWhenSlackReportsMessageDeleted() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_deleted\",\"channel_type\":\"im\",\"channel\":\"D1\",\"deleted_ts\":\"100.2\",\"previous_message\":{\"user\":\"U1\",\"text\":\"old\",\"ts\":\"100.2\"}}}"));

        verify(conversationService).handleDelete("T1", "D1", "U1", "100.2");
    }

    @Test
    void shouldIgnoreBotMessageSubtypesWhenTheyArriveAsDms() {
        dmHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"bot_message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"bot_id\":\"B1\",\"text\":\"hi\",\"ts\":\"100.4\"}}"));

        verify(conversationService, never()).handleDm(any(), any(), any(), any(), any(), any());
    }

    @Test
    void memberJoinedRoutesToJustInTimeNotice() {
        joinHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        verify(joinNoticeHandler).onMemberJoined(eq("T1"), any(JsonNode.class), eq(true));
    }

    @Test
    void staleMemberJoinedReplaySuppressesTheNoticeButStillRegisters() {
        joinHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event_time\":1,\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}"));

        // The durable bot-self-join registration must survive a stale redelivery; only the
        // time-sensitive ephemeral notice is suppressed (noticeAllowed = false).
        verify(joinNoticeHandler).onMemberJoined(eq("T1"), any(JsonNode.class), eq(false));
    }

    @Test
    void uninstallEventsRouteToTeardown() {
        appUninstalledHandler.onMessage(
                inbox("{\"team_id\":\"T1\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"app_uninstalled\"}}"));
        tokensRevokedHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev2\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"bot\":[\"U9\"]}}}"));

        verify(uninstallService).onUninstall("T1", "app_uninstalled", "Ev1");
        verify(uninstallService).onUninstall("T1", "tokens_revoked", "Ev2");
    }

    @Test
    void userTokenOnlyRevocationDoesNotTearDownTheWorkspace() {
        // A member revoking their personal Sign-in-with-Slack authorization fires tokens_revoked with only
        // oauth entries; the app is still installed and the bot token is valid, so nothing may be purged.
        tokensRevokedHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev3\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"oauth\":[\"U1\"],\"bot\":[]}}}"));

        verify(uninstallService, never()).onUninstall(anyString(), anyString(), anyString());
    }

    private static ProviderEvent inbox(String body) {
        ProviderEvent message = mock(ProviderEvent.class);
        when(message.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }
}
