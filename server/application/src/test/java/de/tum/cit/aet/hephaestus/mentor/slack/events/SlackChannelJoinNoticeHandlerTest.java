package de.tum.cit.aet.hephaestus.mentor.slack.events;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Just-in-time join-notice unit tests. Deterministic (all collaborators mocked): the ephemeral consent notice is
 * posted ONLY for a real member joining an actively-ingested channel — never for a non-active channel, an unknown
 * workspace, or the bot's own join. Each test would fail if its gate were removed.
 */
@Tag("unit")
class SlackChannelJoinNoticeHandlerTest extends BaseUnitTest {

    private static final String TEAM = "T1";
    private static final long WORKSPACE_ID = 42L;
    private static final String CHANNEL = "C1";
    private static final String JOINER = "U1";
    private static final String BOT = "Ubot";

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Mock
    private SlackConnections workspaceResolver;

    @Mock
    private SlackChannelConsentGate consentGate;

    @Mock
    private SlackParticipantConsentGate participantConsentGate;

    @Mock
    private SlackConnections slackConnections;

    @Mock
    private SlackInteractiveReplyAdapter replies;

    @Mock
    private SlackChannelConsentService consentService;

    private SlackChannelJoinNoticeHandler handler;

    @BeforeEach
    void setUp() {
        handler = new SlackChannelJoinNoticeHandler(
                workspaceResolver, consentGate, participantConsentGate, slackConnections, replies, consentService);
    }

    private JsonNode joinEvent(String userId, String channelId) {
        ObjectNode event = mapper.createObjectNode();
        event.put("type", "member_joined_channel");
        event.put("user", userId);
        event.put("channel", channelId);
        event.put("channel_type", "C");
        return event;
    }

    @Test
    void activeChannel_realJoiner_postsEphemeralConsentNotice() {
        when(workspaceResolver.resolveWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(consentGate.ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL)).thenReturn(true);
        when(participantConsentGate.ingestionAllowed(WORKSPACE_ID, TEAM, JOINER))
                .thenReturn(true);
        when(slackConnections.findBotUserId(WORKSPACE_ID)).thenReturn(Optional.of(BOT));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventAttempt.none());

        verify(replies)
                .sendEphemeralForWorkspace(
                        eq(WORKSPACE_ID),
                        eq(CHANNEL),
                        eq(JOINER),
                        anyList(),
                        eq(SlackConsentBlocks.lateJoinFallbackText()));
    }

    @Test
    void optedOutJoiner_noOp() {
        when(workspaceResolver.resolveWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(consentGate.ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL)).thenReturn(true);
        when(participantConsentGate.ingestionAllowed(WORKSPACE_ID, TEAM, JOINER))
                .thenReturn(false);
        when(slackConnections.findBotUserId(WORKSPACE_ID)).thenReturn(Optional.of(BOT));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventAttempt.none());

        verify(slackConnections).findBotUserId(WORKSPACE_ID);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void nonActiveChannel_noOp_afterCheckingWhetherJoinerIsTheBot() {
        when(workspaceResolver.resolveWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(slackConnections.findBotUserId(WORKSPACE_ID)).thenReturn(Optional.of(BOT));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventAttempt.none());

        verify(slackConnections).findBotUserId(WORKSPACE_ID);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void botJoiningNonActiveChannel_registersPendingChannelWithoutNotice() {
        when(workspaceResolver.resolveWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(slackConnections.findBotUserId(WORKSPACE_ID)).thenReturn(Optional.of(BOT));

        handler.onMemberJoined(TEAM, joinEvent(BOT, CHANNEL), true, EventAttempt.none());

        verify(consentService).register(eq(WORKSPACE_ID), eq(CHANNEL), eq(null), any());
        verify(consentGate, never()).ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void unknownWorkspace_noOp() {
        when(workspaceResolver.resolveWorkspaceId(TEAM)).thenReturn(Optional.empty());

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventAttempt.none());

        verifyNoInteractions(consentGate);
        verify(slackConnections, never()).findBotUserId(anyLong());
    }

    @Test
    void blankJoinerOrChannel_noOp() {
        handler.onMemberJoined(TEAM, joinEvent("", CHANNEL), true, EventAttempt.none());
        handler.onMemberJoined(TEAM, joinEvent(JOINER, ""), true, EventAttempt.none());

        verifyNoInteractions(workspaceResolver, consentGate, slackConnections);
    }
}
