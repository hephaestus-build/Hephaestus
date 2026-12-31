package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageTeam;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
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
    private SlackChannelConsentGate consentGate;

    @Mock
    private SlackParticipantConsentGate participantConsentGate;

    @Mock
    private MessageTeams teams;

    @Mock
    private SlackInteractiveReplyAdapter replies;

    @Mock
    private SlackChannelConsentService consentService;

    @Mock
    private SlackChannelMemberService members;

    private SlackChannelJoinNoticeHandler handler;

    @BeforeEach
    void setUp() {
        handler = new SlackChannelJoinNoticeHandler(
                consentGate, participantConsentGate, teams, replies, consentService, members);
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
        when(teams.findWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(consentGate.ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL)).thenReturn(true);
        when(participantConsentGate.ingestionAllowed(WORKSPACE_ID, TEAM, JOINER))
                .thenReturn(true);
        when(teams.findActive(WORKSPACE_ID)).thenReturn(Optional.of(messageTeam(TEAM, BOT)));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventSteps.untracked());

        verify(replies)
                .sendEphemeralForWorkspace(
                        eq(WORKSPACE_ID),
                        eq(CHANNEL),
                        eq(JOINER),
                        anyList(),
                        eq(SlackConsentBlocks.lateJoinFallbackText(false)));
    }

    @Test
    void optedOutJoiner_noOp() {
        when(teams.findWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(consentGate.ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL)).thenReturn(true);
        when(participantConsentGate.ingestionAllowed(WORKSPACE_ID, TEAM, JOINER))
                .thenReturn(false);
        when(teams.findActive(WORKSPACE_ID)).thenReturn(Optional.of(messageTeam(TEAM, BOT)));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventSteps.untracked());

        verify(teams).findActive(WORKSPACE_ID);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void nonActiveChannel_noOp_afterCheckingWhetherJoinerIsTheBot() {
        when(teams.findWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(teams.findActive(WORKSPACE_ID)).thenReturn(Optional.of(messageTeam(TEAM, BOT)));

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventSteps.untracked());

        verify(teams).findActive(WORKSPACE_ID);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void botJoiningNonActiveChannel_registersPendingChannelWithoutNotice() {
        when(teams.findWorkspaceId(TEAM)).thenReturn(Optional.of(WORKSPACE_ID));
        when(teams.findActive(WORKSPACE_ID)).thenReturn(Optional.of(messageTeam(TEAM, BOT)));

        handler.onMemberJoined(TEAM, joinEvent(BOT, CHANNEL), true, EventSteps.untracked());

        verify(consentService).register(eq(WORKSPACE_ID), eq(CHANNEL), eq(null), any());
        verify(consentGate, never()).ingestAllowed(WORKSPACE_ID, TEAM, CHANNEL);
        verify(replies, never()).sendEphemeralForWorkspace(anyLong(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void unknownWorkspace_noOp() {
        when(teams.findWorkspaceId(TEAM)).thenReturn(Optional.empty());

        handler.onMemberJoined(TEAM, joinEvent(JOINER, CHANNEL), true, EventSteps.untracked());

        verifyNoInteractions(consentGate);
        verify(teams, never()).findActive(anyLong());
    }

    @Test
    void blankJoinerOrChannel_noOp() {
        handler.onMemberJoined(TEAM, joinEvent("", CHANNEL), true, EventSteps.untracked());
        handler.onMemberJoined(TEAM, joinEvent(JOINER, ""), true, EventSteps.untracked());

        verifyNoInteractions(consentGate, teams);
    }
}
