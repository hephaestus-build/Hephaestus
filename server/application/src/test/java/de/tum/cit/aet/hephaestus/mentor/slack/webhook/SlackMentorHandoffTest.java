package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageTeam;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission.Answer;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission.Receipt;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorIngress;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SlackMentorHandoffTest extends BaseUnitTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String KEY = DeliveryKeys.key(DeliveryKeys.Kind.SLACK, 42L, "T1", "D1", "question");

    @Mock
    private SlackAnswerDeletions deletions;

    @Mock
    private MessageTeams slack;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SlackParticipantConsentGate participants;

    @Mock
    private MentorIngress mentor;

    @Mock
    private Receipt receipt;

    @BeforeEach
    void connect() {
        lenient().when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", null)));
    }

    @Test
    void shouldStopTheIdentifiedAnswerEvenWhenSlackOmitsTheChannelType() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        var event = deletion(tagged("hephaestus_delivery", "answer", 1, KEY));
        event.remove("channel_type");

        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verify(deletions).removed(42L, "T1", "D1", KEY);
    }

    @ParameterizedTest
    @MethodSource("unidentified")
    void shouldStopPendingAnswersInTheDmWhenTheMetadataCannotIdentifyOne(ObjectNode previous) {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));

        assertThat(receive(deletion(previous))).isEqualTo(new Answer.Later(null));
        verify(deletions).removed(42L, "T1", "D1", null);
        verifyNoInteractions(mentor);
    }

    private static Stream<ObjectNode> unidentified() {
        return Stream.of(
                previousMessage(),
                tagged("another_event", "answer", 1, KEY),
                tagged("hephaestus_delivery", "failure", 1, KEY),
                tagged("hephaestus_delivery", "answer", 2, KEY),
                tagged("hephaestus_delivery", "answer", 1, KEY + "0"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "UOTHER")
    void shouldIgnoreAnotherAppsDeletionEvenWithAnswerMetadata(@Nullable String installedBot) {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", installedBot)));

        var result = receive(deletion(tagged("hephaestus_delivery", "answer", 1, KEY)));

        assertThat(result).isEqualTo(new Answer.Later(null));
        verifyNoInteractions(deletions, mentor);
    }

    @Test
    void shouldDiscardTheBotsOwnPostWithoutTreatingItAsADeletion() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        when(mentor.route(any(), any())).thenReturn(Producer.MENTOR);
        var post = previousMessage().put("type", "message").put("channel", "D1").put("channel_type", "im");

        assertThat(receive(post)).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions);
    }

    @Test
    void shouldKeepOnlyTheChannelDeletionWithoutTheQuotedMessage() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        when(channels.findConsentAnnouncedAt(42L, "C1")).thenReturn(Optional.of(Instant.EPOCH));
        var event = deletion(previousMessage()).put("channel", "C1").put("channel_type", "channel");

        var expected = MAPPER.readTree("""
                {"team_id":"T1","event":{"type":"message","subtype":"message_deleted",
                 "channel":"C1","deleted_ts":"1790000000.000100"}}
                """);
        assertThat(receive(event)).isEqualTo(new Answer.Later(MAPPER.writeValueAsString(expected)));
        verifyNoInteractions(deletions, mentor);
    }

    @Test
    void shouldLeaveTheDmDeletionInTheInboxWithoutAnActiveTeam() {
        when(slack.findActive(42L)).thenReturn(Optional.empty());

        assertThat(receive(deletion(previousMessage()))).isEqualTo(new Answer.Later(null));
        verifyNoInteractions(deletions, mentor);
    }

    @Test
    void shouldDiscardANewMessageInAPausedChannel() {
        when(participants.admitIngestionWrite(42L, "T1", "U1", "1790000000.000100"))
                .thenReturn(true);
        when(channels.holdForWrite(42L, "C1")).thenReturn(Optional.of(7L));
        when(channels.findConsentState(42L, "T1", "C1")).thenReturn(Optional.of(ConsentState.PAUSED));
        var event = MAPPER.createObjectNode()
                .put("type", "message")
                .put("channel", "C1")
                .put("channel_type", "channel")
                .put("user", "U1")
                .put("ts", "1790000000.000100");

        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions, mentor);
    }

    private Answer receive(ObjectNode event) {
        var handoff = new SlackMentorHandoff(
                MAPPER,
                deletions,
                slack,
                mock(SlackConversationIdentityResolver.class),
                mentor,
                channels,
                new SlackChannelConsentGate(slack, channels),
                participants,
                true);
        var envelope = MAPPER.createObjectNode()
                .put("type", "event_callback")
                .put("event_id", "Ev1")
                .put("team_id", "T1");
        envelope.set("event", event);
        return handoff.receive(new Event("slack", "message", 42L, Instant.EPOCH, envelope.toString(), null), receipt);
    }

    private static ObjectNode deletion(ObjectNode previous) {
        var event = MAPPER.createObjectNode()
                .put("type", "message")
                .put("subtype", "message_deleted")
                .put("channel", "D1")
                .put("channel_type", "im")
                .put("deleted_ts", "1790000000.000100")
                .put("event_ts", "1790000001.000100");
        event.set("previous_message", previous);
        return event;
    }

    private static ObjectNode previousMessage() {
        return MAPPER.createObjectNode()
                .put("ts", "1790000000.000100")
                .put("user", "UBOT")
                .put("bot_id", "B1")
                .put("text", "quoted answer");
    }

    private static ObjectNode tagged(String type, String kind, int version, String key) {
        var previous = previousMessage();
        previous.putObject("metadata")
                .put("event_type", type)
                .putObject("event_payload")
                .put("v", version)
                .put("kind", kind)
                .put("key", key);
        return previous;
    }
}
