package de.tum.cit.aet.hephaestus.integration.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SlackMentorEventTest extends BaseUnitTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final ConnectionConfig.SlackConfig BINDING =
            new ConnectionConfig.SlackConfig("T1", "UBOT", null, "Slack", null, Set.of());

    @Test
    void shouldReadTheTeamFromTheAuthorizationWhenTheEnvelopeNamesNone() {
        var event = SlackMentorEvent.from(MAPPER.readTree("""
                        {"type":"event_callback","event_id":"Ev1","authorizations":[{"team_id":"T1"}],
                         "event":{"type":"message","channel":"D1","channel_type":"im","user":"U1",
                                  "ts":"1790000000.000100","thread_ts":"1790000000.000100"}}
                        """), BINDING)
                .orElseThrow();

        assertThat(event.kind()).isEqualTo(IngressKind.MESSAGE);
        assertThat(event.threadRoot()).isNull();
        assertThat(event.fromApp()).isFalse();
    }

    @Test
    void shouldNameNoAuthorWhenADeletionCarriesNone() {
        var event = SlackMentorEvent.from(MAPPER.readTree("""
                        {"type":"event_callback","event_id":"Ev1","team_id":"T1",
                         "event":{"type":"message","subtype":"message_deleted","channel":"D1",
                                  "deleted_ts":"1790000000.000100","event_ts":"1790000009.000100"}}
                        """), BINDING)
                .orElseThrow();

        assertThat(event.author()).isNull();
        assertThat(event.sourceTs()).isEqualTo("1790000000.000100");
        assertThat(event.revision()).isEqualTo("1790000009.000100");
    }

    @Test
    void shouldMarkTheBindingsOwnBotAsAnApp() {
        var event = SlackMentorEvent.from(MAPPER.readTree("""
                        {"type":"event_callback","event_id":"Ev1","team_id":"T1",
                         "event":{"type":"message","channel":"D1","channel_type":"im","user":"UBOT",
                                  "ts":"1790000000.000100"}}
                        """), BINDING)
                .orElseThrow();

        assertThat(event.fromApp()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // another team
                """
                {"team_id":"T2","event":{"channel":"D1","channel_type":"im","user":"U1","ts":"1790000000.000100"}}
                """,
                // a group DM
                """
                {"team_id":"T1","event":{"channel":"G1","channel_type":"mpim","user":"U1","ts":"1790000000.000100"}}
                """,
                // a new message without its channel type
                """
                {"team_id":"T1","event":{"channel":"D1","user":"U1","ts":"1790000000.000100"}}
                """,
                // a file share
                """
                {"team_id":"T1","event":{"subtype":"file_share","channel":"D1","channel_type":"im","user":"U1",
                 "ts":"1790000000.000100"}}
                """,
                // a thread summary change, which carries no edit
                """
                {"team_id":"T1","event":{"subtype":"message_changed","channel":"D1",
                 "message":{"user":"U1","ts":"1790000000.000100"}}}
                """,
                // a malformed timestamp
                """
                {"team_id":"T1","event":{"channel":"D1","channel_type":"im","user":"U1","ts":"1790000000"}}
                """,
                // a parent newer than its reply
                """
                {"team_id":"T1","event":{"channel":"D1","channel_type":"im","user":"U1","ts":"1790000000.000100",
                 "thread_ts":"1790000001.000100"}}
                """,
                // a deletion whose previous message is another one
                """
                {"team_id":"T1","event":{"subtype":"message_deleted","channel":"D1","deleted_ts":"1790000000.000100",
                 "event_ts":"1790000009.000100","previous_message":{"user":"U1","ts":"1790000000.000200"}}}
                """
            })
    void shouldReadNothingFromADeliveryThatIsNoWellFormedDmEvent(String partial) {
        var envelope = (ObjectNode) MAPPER.readTree(partial);
        envelope.put("type", "event_callback").put("event_id", "Ev1");
        ((ObjectNode) envelope.path("event")).put("type", "message");

        assertThat(SlackMentorEvent.from(envelope, BINDING)).isEmpty();
    }
}
