package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageTeam;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission.Answer;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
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

class SlackMessageAdmissionTest extends BaseUnitTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String KEY = DeliveryKeys.key(DeliveryKeys.Kind.SLACK, 42L, "T1", "D1", "question");

    @Mock
    private SlackAnswerDeletions deletions;

    @Mock
    private MessageTeams slack;

    @Mock
    private SlackChannelMembers membership;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SlackMessageRepository messages;

    @Mock
    private SlackThreadRepository threads;

    @Mock
    private SlackParticipantConsentGate participants;

    @BeforeEach
    void connect() {
        lenient().when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", null)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopTheIdentifiedAnswerWhenTheChannelTypeIsAbsentOrNull(boolean explicitNull) {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        var event = deletion(tagged("hephaestus_delivery", "answer", 1, KEY));
        if (explicitNull) event.putNull("channel_type");
        else event.remove("channel_type");

        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verify(deletions).removed(42L, "T1", "D1", KEY);
    }

    @ParameterizedTest
    @MethodSource("unidentified")
    void shouldStopPendingAnswersInTheDmWhenTheMetadataCannotIdentifyOne(ObjectNode previous) {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));

        assertThat(receive(deletion(previous))).isEqualTo(new Answer.Later(null));
        verify(deletions).removed(42L, "T1", "D1", null);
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
        verifyNoInteractions(deletions);
    }

    @Test
    void shouldKeepOnlyTheChannelDeletionWithoutTheQuotedMessage() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        when(channels.findConsentAnnouncedAt(42L, "T1", "C1")).thenReturn(Optional.of(Instant.EPOCH));
        var event = deletion(previousMessage()).put("channel", "C1").put("channel_type", "channel");

        var expected = MAPPER.readTree("""
            {"team_id":"T1","event":{"type":"message","subtype":"message_deleted",
             "channel":"C1","deleted_ts":"1790000000.000100"}}
            """);
        assertThat(receive(event)).isEqualTo(new Answer.Later(MAPPER.writeValueAsString(expected)));
        verifyNoInteractions(deletions);
    }

    /** The stored thread can be gone, so the deletion of a reply names its thread. */
    @Test
    void shouldKeepTheThreadOfADeletedReplyInAChannel() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        when(channels.findConsentAnnouncedAt(42L, "T1", "C1")).thenReturn(Optional.of(Instant.EPOCH));
        var reply = deletion(previousMessage().put("thread_ts", "1780000000.000100"))
                .put("channel", "C1")
                .put("channel_type", "channel");

        assertThat(receive(reply)).isEqualTo(channelDeletion("1780000000.000100"));
    }

    private static Answer.Later channelDeletion(String thread) {
        return new Answer.Later(MAPPER.writeValueAsString(MAPPER.readTree("""
            {"team_id":"T1","event":{"type":"message","subtype":"message_deleted",
             "channel":"C1","deleted_ts":"1790000000.000100","previous_message":{"thread_ts":"%s"}}}
            """.formatted(thread))));
    }

    @Test
    void shouldLeaveTheDmDeletionInTheInboxWithoutAnActiveTeam() {
        when(slack.findActive(42L)).thenReturn(Optional.empty());

        assertThat(receive(deletion(previousMessage()))).isEqualTo(new Answer.Later(null));
        verifyNoInteractions(deletions);
    }

    @Test
    void shouldDiscardANewMessageInAPausedChannel() {
        when(participants.admitIngestionWrite(42L, "T1", "U1", "1790000000.000100"))
                .thenReturn(true);
        when(channels.holdForWrite(42L, "C1")).thenReturn(Optional.of(7L));
        when(channels.findConsentState(42L, 1L, "T1", "C1")).thenReturn(Optional.of(ConsentState.PAUSED));
        var event = MAPPER.createObjectNode()
                .put("type", "message")
                .put("channel", "C1")
                .put("channel_type", "channel")
                .put("user", "U1")
                .put("ts", "1790000000.000100");

        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"event_id", "deleted_ts", "event_ts", "thread_ts"})
    void shouldIgnoreANumericDeletionIdentifierOrTimestamp(String field) {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        var previous = previousMessage();
        var event = deletion(previous);
        var envelope = envelope(event);
        switch (field) {
            case "event_id" -> envelope.put(field, 123);
            case "thread_ts" -> previous.put(field, 1790000000.000100);
            default -> event.put(field, 1790000000.000100);
        }

        receiveEnvelope(envelope);

        verifyNoInteractions(deletions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1790000000.1", "1790000000.0000001", "1790000001.000000", "+790000000.000000", ""})
    void shouldRejectAnInvalidParentBeforeLookingUpTheAuthor(String parent) {
        var event = MAPPER.createObjectNode()
                .put("type", "message")
                .put("channel_type", "channel")
                .put("channel", "C1")
                .put("user", "U1")
                .put("ts", "1790000000.000001")
                .put("thread_ts", parent);
        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(participants, channels);
    }

    @Test
    void withdrawsChangedMembershipOnTheReceivingConnectionOnly() {
        var event = MAPPER.createObjectNode().put("type", "user_change");
        var user = event.putObject("user")
                .put("id", "U1")
                .put("deleted", false)
                .put("is_restricted", true)
                .put("is_ultra_restricted", false);
        assertThat(receiveEnvelope(envelope(event).put("team_id", "T2"))).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(membership);
        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verify(membership).invalidateMember(42, 1, "T1", "U1", false, true);
        user.put("deleted", true);
        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verify(membership).invalidateMember(42, 1, "T1", "U1", true, true);
    }

    @Test
    void shouldInvalidateWithoutStoringFileAndReactionEvents() {
        var event = MAPPER.createObjectNode().put("type", "reaction_removed");
        event.putObject("item").put("channel", "C1").put("ts", "1790000000.000001");
        assertThat(receive(event)).isEqualTo(new Answer.StoreNothing());
        verify(channels).invalidateDetails(42, "T1", "C1");
        verify(messages).clearDetails(42, "T1", "C1", "1790000000.000001");
        assertThat(receive(
                        MAPPER.createObjectNode().put("type", "file_unshared").put("file_id", "F1")))
                .isEqualTo(new Answer.StoreNothing());
        verify(channels).invalidateDetails(42, "T1", null);
        verify(messages).clearFile(42, "T1", "F1");
        verifyNoInteractions(participants);
    }

    @Test
    void shouldIgnoreInvalidationsForAnotherTeamOrMalformedKeys() {
        var event = MAPPER.createObjectNode().put("type", "file_deleted").put("file_id", "F1");
        assertThat(receiveEnvelope(envelope(event).put("team_id", "T2"))).isEqualTo(new Answer.StoreNothing());
        assertThat(receive(event.put("file_id", "a/b"))).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(channels, messages);
    }

    @Test
    void shouldKeepThatAReplyOfAnAppExistsButNothingElseOfIt() {
        var reply = MAPPER.createObjectNode()
                .put("type", "message")
                .put("subtype", "bot_message")
                .put("channel", "C1")
                .put("channel_type", "channel")
                .put("bot_id", "B1")
                .put("ts", "1790000001.000001")
                .put("thread_ts", "1790000000.000001")
                .put("text", "deployed");

        assertThat(receive(reply)).isEqualTo(new Answer.StoreNothing());
        verify(threads).markUnstoredReply(42L, "T1", "C1", "1790000000.000001");
    }

    private static ObjectNode direct() {
        return MAPPER.createObjectNode()
                .put("type", "message")
                .put("channel_type", "im")
                .put("channel", "D1")
                .put("user", "U1")
                .put("ts", "1790000000.000100")
                .put("text", "Why?");
    }

    @Test
    void shouldQueueOnlyDirectMessagesFromTheReceivingTeamAndConnection() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        assertThat(receive(direct())).isEqualTo(new Answer.Later(null));
        assertThat(receiveEnvelope(envelope(direct()), null)).isEqualTo(new Answer.StoreNothing());
        assertThat(receiveEnvelope(envelope(direct()), 2L)).isEqualTo(new Answer.StoreNothing());
        assertThat(receiveEnvelope(envelope(direct()).put("team_id", "T2"))).isEqualTo(new Answer.StoreNothing());
        assertThat(receive(direct().put("channel", "C1"))).isEqualTo(new Answer.StoreNothing());
        assertThat(receive(direct().put("thread_ts", "1790000001.000100"))).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions, participants, channels);
    }

    @Test
    void shouldDropBotMessagesAndEditsEvenWhenOurOwnUserHasNoBotMarker() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        assertThat(receive(direct().put("bot_id", "B1"))).isEqualTo(new Answer.StoreNothing());
        assertThat(receive(direct().put("user", "UBOT"))).isEqualTo(new Answer.StoreNothing());
        var edit = direct().put("subtype", "message_changed");
        var message = edit.putObject("message")
                .put("ts", "1790000000.000100")
                .put("user", "UBOT")
                .put("text", "Correction");
        message.putObject("edited").put("ts", "1790000002.000100");
        assertThat(receive(edit)).isEqualTo(new Answer.StoreNothing());
        message.put("user", "U1");
        assertThat(receive(edit)).isEqualTo(new Answer.Later(null));
        assertThat(receive(direct().put("channel", "C1")
                        .put("channel_type", "channel")
                        .put("user", "UBOT")))
                .isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions, participants, channels);
    }

    @Test
    void shouldNotApplyAnAnswerDeletionToAReplacedConnection() {
        when(slack.findActive(42L)).thenReturn(Optional.of(messageTeam("T1", "UBOT")));
        assertThat(receiveEnvelope(envelope(deletion(previousMessage())), 2L)).isEqualTo(new Answer.StoreNothing());
        verifyNoInteractions(deletions);
    }

    private Answer receive(ObjectNode event) {
        return receiveEnvelope(envelope(event));
    }

    private Answer receiveEnvelope(ObjectNode envelope) {
        return receiveEnvelope(envelope, 1L);
    }

    private Answer receiveEnvelope(ObjectNode envelope, @Nullable Long connection) {
        var handoff = new SlackMessageAdmission(
                MAPPER,
                deletions,
                membership,
                slack,
                channels,
                messages,
                threads,
                new SlackChannelConsentGate(slack, channels),
                participants,
                true);
        return handoff.receive(
                new Event("slack", "message", 42L, Instant.EPOCH, envelope.toString(), null, connection));
    }

    private static ObjectNode envelope(ObjectNode event) {
        return MAPPER.createObjectNode()
                .put("type", "event_callback")
                .put("event_id", "Ev1")
                .put("team_id", "T1")
                .set("event", event);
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
