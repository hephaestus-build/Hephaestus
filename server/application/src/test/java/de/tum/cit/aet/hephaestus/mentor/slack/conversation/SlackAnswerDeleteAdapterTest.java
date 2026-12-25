package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SlackAnswerDeleteAdapterTest extends BaseUnitTest {
    private static final String LOCATOR = "slack:T1/D9/1700000000.000100?question=0f8fad5b-d9cb-469f-a165-70867728950e";

    private static final Instant DELETED = Instant.parse("2026-12-24T08:00:00.123456Z");

    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final ConnectionQueries connections = mock(ConnectionQueries.class);
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);

    private SlackAnswerDeleteAdapter adapter(Map<String, Object> slack) {
        return new SlackAnswerDeleteAdapter(
                new StaticListableBeanFactory(slack).getBeanProvider(SlackReplyDeletion.class), connections, mapper);
    }

    private ActionResult attempt(Map<String, Object> slack) {
        return adapter(slack)
                .execute(new ActionAttempt(
                        UUID.randomUUID(),
                        7L,
                        ActionKind.SLACK_ANSWER_DELETE,
                        "slack_answer_delete:0f8fad5b-d9cb-469f-a165-70867728950e",
                        "v0:key",
                        payload(),
                        1,
                        1L,
                        false,
                        false,
                        null,
                        proof -> true,
                        null));
    }

    private static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(new Outcome.Deleted(), new ActionResult.Done(null)),
                Arguments.of(new Outcome.AlreadyGone(), new ActionResult.Done(null)),
                Arguments.of(
                        new Outcome.NotDeletable("cant_delete_message"),
                        new ActionResult.Failed(ActionStopReason.REJECTED)),
                Arguments.of(
                        new Outcome.NotDeletable("no_active_slack_connection"),
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE)),
                Arguments.of(
                        new Outcome.NotDeletable("credential_unreadable"),
                        new ActionResult.Retry(Duration.ofSeconds(30))),
                Arguments.of(
                        new Outcome.Transient("silent_mode_engaged", null),
                        new ActionResult.Retry(Duration.ofSeconds(30))),
                Arguments.of(
                        new Outcome.Transient("ratelimited", Duration.ofSeconds(90)),
                        new ActionResult.NotWritten(Duration.ofSeconds(90))),
                Arguments.of(new Outcome.Transient("not_admitted", null), new ActionResult.Abandoned()));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldEndTheDeleteByTheAnswerOfSlack(Outcome outcome, ActionResult expected) {
        when(port.delete(eq(7L), eq(LOCATOR), any())).thenReturn(outcome);

        assertThat(attempt(Map.of("deletion", port))).isEqualTo(expected);
    }

    @Test
    void shouldCancelTheDeleteWhenSlackIsOffOnThisServer() {
        assertThat(attempt(Map.of())).isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
    }

    /** The outbox reads the payload type of each kind at the start of the server. */
    @Test
    void shouldDeclareAPayloadThatTheOutboxCanSelect() {
        assertThat(adapter(Map.of()).variants()).isNotNull();
    }

    @ParameterizedTest(name = "active {0} seconds after the delete of the question")
    @CsvSource({"-1, true", "0, true", "1, false"})
    void shouldDeleteOnlyThroughAConnectionThatWasActiveAtTheDeleteOfTheQuestion(int seconds, boolean current) {
        when(connections.activeSince(7L, IntegrationKind.SLACK)).thenReturn(Optional.of(DELETED.plusSeconds(seconds)));

        assertThat(adapter(Map.of()).sourceIsCurrent(7L, payload(), false)).isEqualTo(current);
    }

    @Test
    void shouldStillDeleteTheAnswerWhileTheWorkspaceIsNotActive() {
        assertThat(adapter(Map.of()).whileInactive("slack_answer_delete", payload()))
                .isEqualTo(InactiveWorkspace.ADAPTER_DECIDES);
    }

    private JsonNode payload() {
        return mapper.valueToTree(new ConversationSlackReplies.AnswerDeletion(LOCATOR, DELETED));
    }
}
