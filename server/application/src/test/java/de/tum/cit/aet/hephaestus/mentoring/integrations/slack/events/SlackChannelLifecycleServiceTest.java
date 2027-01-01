package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The lifecycle decision table: which Slack-side channel event maps onto which consent side effect, and that an
 * unresolved workspace or a blank channel id is always a silent no-op (the handlers run on the inbox consumer and
 * must never throw).
 */
@Tag("unit")
class SlackChannelLifecycleServiceTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final String TEAM = "T1";
    private static final Instant DELETED_AT = Instant.parse("2026-01-02T00:00:00Z");
    private static final Instant LEFT_AT = Instant.ofEpochSecond(1_700_000_000L, 100_000L);
    private static final String CHANNEL = "C1";

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Mock
    private MessageTeams teams;

    @Mock
    private MessageHistory history;

    @Mock
    private SlackChannelConsentService consentService;

    private SlackChannelLifecycleService service;

    @BeforeEach
    void setUp() {
        service = new SlackChannelLifecycleService(teams, history, consentService);
        lenient().when(teams.findActive(WORKSPACE)).thenReturn(Optional.of(ConnectionFixtures.messageTeam(TEAM, null)));
        lenient()
                .when(history.findStored(WORKSPACE))
                .thenReturn(List.of(new StoredTeam(WORKSPACE, 1, TEAM, null, false)));
    }

    @Test
    void botRemoved_pausesTheChannel() {
        service.onBotRemoved(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), EventSteps.untracked());

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WORKSPACE),
                        eq(CHANNEL),
                        eq(LEFT_AT),
                        eq(PauseReason.APP_REMOVED),
                        eq("bot removed from channel"),
                        any());
    }

    @Test
    void archived_pausesTheChannel() {
        service.onArchived(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), EventSteps.untracked());

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WORKSPACE),
                        eq(CHANNEL),
                        eq(LEFT_AT),
                        eq(PauseReason.ARCHIVED),
                        eq("channel archived"),
                        any());
    }

    @Test
    void deleted_revokesAndErases() {
        service.onDeleted(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), DELETED_AT, EventSteps.untracked());

        verify(consentService)
                .revokeForPlatformEvent(
                        eq(WORKSPACE), eq(CHANNEL), eq(DELETED_AT), eq("channel deleted in Slack"), any());
    }

    @Test
    void anUnavailableChannelWithoutATimePausesTheChannel() {
        ObjectNode event = mapper.createObjectNode().put("channel", CHANNEL);

        service.onBotRemoved(new Receiver(42L, 1L), TEAM, event, EventSteps.untracked());

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WORKSPACE),
                        eq(CHANNEL),
                        eq(null),
                        eq(PauseReason.APP_REMOVED),
                        eq("bot removed from channel"),
                        any());
    }

    @Test
    void aRemovedApp_takesOnlyTheDeletionOfAChannel() {
        when(teams.findActive(WORKSPACE)).thenReturn(Optional.empty());

        service.onBotRemoved(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), EventSteps.untracked());
        service.onArchived(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), EventSteps.untracked());
        service.onDeleted(new Receiver(42L, 1L), TEAM, stringChannelEvent(CHANNEL), DELETED_AT, EventSteps.untracked());

        verify(consentService)
                .revokeForPlatformEvent(
                        eq(WORKSPACE), eq(CHANNEL), eq(DELETED_AT), eq("channel deleted in Slack"), any());
        verifyNoMoreInteractions(consentService);
    }

    @Test
    void renamed_healsTheStoredName() {
        ObjectNode event = mapper.createObjectNode();
        ObjectNode channel = event.putObject("channel");
        channel.put("id", CHANNEL);
        channel.put("name", "new-name");

        service.onRenamed(new Receiver(42L, 1L), TEAM, event, EventSteps.untracked());

        verify(consentService).renameChannel(eq(WORKSPACE), eq(CHANNEL), eq("new-name"), any());
    }

    @Test
    void unresolvedTeam_isANoOpForEveryEvent() {

        JsonNode event = stringChannelEvent(CHANNEL);

        service.onBotRemoved(new Receiver(42L, 1L), "T-unknown", event, EventSteps.untracked());
        service.onArchived(new Receiver(42L, 1L), "T-unknown", event, EventSteps.untracked());
        service.onDeleted(new Receiver(42L, 1L), "T-unknown", event, DELETED_AT, EventSteps.untracked());
        service.onRenamed(new Receiver(42L, 1L), "T-unknown", event, EventSteps.untracked());

        verifyNoInteractions(consentService);
    }

    @Test
    void blankChannel_isANoOp() {
        service.onBotRemoved(new Receiver(42L, 1L), TEAM, stringChannelEvent(""), EventSteps.untracked());
        service.onDeleted(new Receiver(42L, 1L), TEAM, mapper.createObjectNode(), DELETED_AT, EventSteps.untracked());

        verifyNoInteractions(consentService);
    }

    private JsonNode stringChannelEvent(String channelId) {
        ObjectNode event = mapper.createObjectNode();
        event.put("channel", channelId);
        event.put("event_ts", "1700000000.000100");
        return event;
    }
}
