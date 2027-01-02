package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Producer↔consumer subject-grammar agreement for every Slack Events API event we handle. */
class SlackSubjectRoundTripTest extends BaseUnitTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID APP = UUID.randomUUID();
    private static final SlackSubjectKeyDeriver DERIVER = new SlackSubjectKeyDeriver();
    private static final SlackSubjectParser PARSER = new SlackSubjectParser();

    @ParameterizedTest(name = "{1}")
    @MethodSource("events")
    void producerSubjectIsDeliveredToTheExpectedHandler(String body, String expectedSubject, EventTypeKey expectedKey) {
        JsonNode payload = MAPPER.readTree(body);

        String producerSubject = DERIVER.subjectFor(payload);

        assertThat(producerSubject).isEqualTo(expectedSubject);
        assertThat(PARSER.parse(producerSubject)).isEqualTo(expectedKey);
        assertThat(producerSubject.split("\\.", -1)).hasSize(4);
    }

    @Test
    void shouldNameTheTeamAsSlackWritesIt() {
        var event = DERIVER.read(
                APP,
                MAPPER.readTree(
                        "{\"team_id\":\"T.dotted\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\"}}"));

        assertThat(event.subject()).isEqualTo("slack.T~dotted.C1.message");
        assertThat(event.sender()).isEqualTo(new Team("https://slack.com", "T.dotted", APP));
        assertThat(DERIVER.read(APP, MAPPER.readTree("{\"event\":{\"type\":\"message\"}}"))
                        .sender())
                .as("nobody receives an event without a team")
                .isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "app_uninstalled, '', true",
        "tokens_revoked, '', true",
        "channel_deleted, '', true",
        "group_deleted, '', true",
        "message, message_deleted, true",
        "message, message_changed, false",
        "message, '', false",
        "team_rename, message_deleted, false",
        "channel_archive, '', false",
        "channel_left, '', false",
    })
    void shouldSayWhichEventsOnlyRemove(String type, String subtype, boolean expected) {
        var event = DERIVER.read(
                APP,
                MAPPER.readTree(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"%s\",\"subtype\":\"%s\",\"channel\":\"app_uninstalled\"}}"
                                .formatted(type, subtype)));

        assertThat(event.onlyRemoves()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "'\"ts\":\"100.1\"' | D9/100.1",
                "'\"subtype\":\"message_changed\",\"ts\":\"200.1\",\"message\":{\"ts\":\"100.1\"}' | D9/100.1",
                "'\"subtype\":\"message_deleted\",\"ts\":\"200.1\",\"deleted_ts\":\"100.1\"' | D9/100.1",
                "'\"subtype\":\"message_deleted\",\"ts\":\"200.1\",\"previous_message\":{\"ts\":\"100.1\"}' | D9/100.1",
                "'\"subtype\":\"message_deleted\",\"ts\":\"200.1\"' | "
            })
    void shouldNameTheMessageThatAnEventBringsEditsOrDeletes(String fields, @Nullable String source) {
        var event = DERIVER.read(
                APP,
                MAPPER.readTree(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D9\",%s}}"
                                .formatted(fields)));

        if (source == null) assertThat(event.about()).isEmpty();
        else assertThat(event.about()).containsExactly("message:" + source);
    }

    @Test
    void shouldGiveAnEditedDirectMessageTheScopeOfItsMessage() {
        String message =
                "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D9\",\"user\":\"U1\",\"ts\":\"100.1\"}}";
        String edit =
                "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"im\",\"channel\":\"D9\",\"message\":{\"ts\":\"100.1\",\"user\":\"U1\"}}}";

        assertThat(DERIVER.subjectFor(MAPPER.readTree(edit)))
                .isEqualTo(DERIVER.subjectFor(MAPPER.readTree(message)))
                .isEqualTo("slack.T1.U1.message_im");
    }

    @Test
    void dedupUsesSlackEventIdBeforeHashFallback() {
        JsonNode payload = MAPPER.readTree(
                "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event_id\":\"Ev9\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\"}}");

        assertThat(DERIVER.dedupIdFor(payload)).isEqualTo("slack-Ev9");
    }

    @Test
    void shouldGiveARepeatedDeliveryWithoutAnEventIdTheSameKey() {
        String message =
                "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"user\":\"U1\",\"ts\":\"100.1\"}}";
        String nextMessage = message.replace("100.1", "100.2");
        String otherTeam = message.replace("\"T1\"", "\"T2\"");

        assertThat(dedupKey(message)).startsWith("slack-").isEqualTo(dedupKey(message));
        assertThat(dedupKey(nextMessage)).isNotEqualTo(dedupKey(message));
        assertThat(dedupKey(otherTeam)).isNotEqualTo(dedupKey(message));
    }

    @Test
    void shouldGiveTwoEditsOfOneMessageTheirOwnKeys() {
        String edit =
                "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"subtype\":\"message_changed\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"event_ts\":\"200.1\",\"message\":{\"ts\":\"100.1\"},\"previous_message\":{\"ts\":\"100.1\"}}}";

        assertThat(dedupKey(edit.replace("200.1", "200.2"))).isNotEqualTo(dedupKey(edit));
    }

    @Test
    void shouldKeyABodyThatIsNoJsonByItsBytes() {
        assertThat(dedupKey("{not json")).startsWith("slack-").isEqualTo(dedupKey("{not json"));
        assertThat(dedupKey("{other")).isNotEqualTo(dedupKey("{not json"));
    }

    private static String dedupKey(String body) {
        return DERIVER.deriveDedupKey(body.getBytes(StandardCharsets.UTF_8));
    }

    static Stream<Arguments> events() {
        return Stream.of(
                Arguments.of(
                        "{\"type\":\"event_callback\",\"authorizations\":[{\"team_id\":\"T1\"}],\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\"}}",
                        "slack.T1.C1.message",
                        new EventTypeKey(IntegrationKind.SLACK, "message")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"mpim\",\"channel\":\"G1\"}}",
                        "slack.T1.G1.message_mpim",
                        new EventTypeKey(IntegrationKind.SLACK, "message_mpim")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"channel_rename\",\"channel\":{\"id\":\"C1\"}}}",
                        "slack.T1.workspace.channel_rename",
                        new EventTypeKey(IntegrationKind.SLACK, "channel_rename")),
                Arguments.of(
                        "{\"type\":\"app_rate_limited\",\"team_id\":\"T1\"}",
                        "slack.T1.workspace.unknown",
                        new EventTypeKey(IntegrationKind.SLACK, "unknown")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"channel\",\"channel\":\"C1\",\"ts\":\"100.1\"}}",
                        "slack.T1.C1.message",
                        new EventTypeKey(IntegrationKind.SLACK, "message")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T.dotted\",\"event\":{\"type\":\"message\",\"channel_type\":\"group\",\"channel\":\"G.dotted\",\"ts\":\"100.1\"}}",
                        "slack.T~dotted.G~dotted.message",
                        new EventTypeKey(IntegrationKind.SLACK, "message")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D1\",\"user\":\"U1\"}}",
                        "slack.T1.U1.message_im",
                        new EventTypeKey(IntegrationKind.SLACK, "message_im")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"app_home_opened\",\"user\":\"U1\"}}",
                        "slack.T1.U1.app_home_opened",
                        new EventTypeKey(IntegrationKind.SLACK, "app_home_opened")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"member_joined_channel\",\"channel\":\"C1\",\"user\":\"U1\"}}",
                        "slack.T1.C1.member_joined_channel",
                        new EventTypeKey(IntegrationKind.SLACK, "member_joined_channel")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"app_uninstalled\"}}",
                        "slack.T1.workspace.app_uninstalled",
                        new EventTypeKey(IntegrationKind.SLACK, "app_uninstalled")),
                Arguments.of(
                        "{\"type\":\"event_callback\",\"team_id\":\"T1\",\"event\":{\"type\":\"tokens_revoked\"}}",
                        "slack.T1.workspace.tokens_revoked",
                        new EventTypeKey(IntegrationKind.SLACK, "tokens_revoked")));
    }
}
