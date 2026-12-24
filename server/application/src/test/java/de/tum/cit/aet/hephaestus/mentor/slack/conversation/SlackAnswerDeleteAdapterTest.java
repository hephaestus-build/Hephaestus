package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SlackAnswerDeleteAdapterTest extends BaseUnitTest {
    private static final String LOCATOR = "slack:T1/D9/1700000000.000100?question=0f8fad5b-d9cb-469f-a165-70867728950e";

    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);

    private SlackAnswerDeleteAdapter adapter(Map<String, Object> slack) {
        return new SlackAnswerDeleteAdapter(
                new StaticListableBeanFactory(slack).getBeanProvider(SlackReplyDeletion.class), mapper);
    }

    private ActionResult attempt(Map<String, Object> slack) {
        return adapter(slack)
                .execute(new ActionAttempt(
                        UUID.randomUUID(),
                        7L,
                        ActionKind.SLACK_ANSWER_DELETE,
                        "slack_answer_delete:0f8fad5b-d9cb-469f-a165-70867728950e",
                        "v0:key",
                        mapper.createObjectNode().put("locator", LOCATOR),
                        1,
                        1L,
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
                        new ActionResult.Defer(Duration.ofSeconds(90))),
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
    void shouldDeclareThePayloadThatTheOutboxStores() {
        assertThat(mapper.valueToTree(new ConversationSlackReplies.AnswerDeletion(LOCATOR))
                        .toString())
                .isEqualTo("{\"locator\":\"" + LOCATOR + "\"}");
        assertThat(adapter(Map.of()).variants()).isNotNull();
    }
}
