package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;

/** What the turn's routes decide without a turn: the words of a failure and the limits that the host shares. */
class ConversationTurnControllerTest extends BaseUnitTest {

    private static final TurnAttempt TURN =
            new TurnAttempt(UUID.randomUUID(), 1L, 2L, UUID.randomUUID(), 1, UUID.randomUUID());

    /** The developer reads the server's words. The operator's cause names the reason, and never free text of a host. */
    @ParameterizedTest(name = "{0}, {1}")
    @CsvSource(nullValues = "none", textBlock = """
                    DEADLINE, deadline, DEADLINE: deadline
                    STALLED, upstream_stalled, STALLED: upstream_stalled
                    ERROR, provider_unavailable, ERROR: provider_unavailable
                    ERROR, provider said: rate limited for alice@example.com, ERROR: unrecognized
                    ERROR, none, ERROR
                    none, none, ERROR
                    """)
    void shouldWordAFailureForTheDeveloperAndNameItsKindForTheOperator(
            ConversationTurnController.@Nullable FailureReason reason, @Nullable String detail, String cause) {
        ConversationTurnCompletion completion = mock();
        ConversationTurns turns = mock();
        doAnswer(call -> call.<Function<TurnAttempt, ?>>getArgument(2).apply(TURN))
                .when(turns)
                .write(any(), eq(true), any());
        var controller = new ConversationTurnController(mock(), completion, turns, mock());

        controller.end(
                mock(),
                new ConversationTurnController.EndRequest(
                        ConversationTurnController.Outcome.FAILED, List.of(), reason, detail, null));

        var ending = ArgumentCaptor.forClass(ConversationTurnCompletion.Ending.class);
        verify(completion).end(anyLong(), any(), anyInt(), any(), ending.capture());
        assertThat(ending.getValue().outcome()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ending.getValue().cause()).isEqualTo("its conversation sandbox reported " + cause);
        assertThat(ending.getValue().error())
                .isEqualTo(
                        reason == null
                                ? ConversationTurns.COULD_NOT_FINISH
                                : switch (reason) {
                                    case DEADLINE -> ConversationTurnCompletion.TOOK_TOO_LONG;
                                    case STALLED -> ConversationTurns.MODEL_STOPPED_ANSWERING;
                                    case ERROR -> ConversationTurns.COULD_NOT_FINISH;
                                });
    }

    /**
     * Every model call of a turn sends the system prompt again. Detail that only some answers need belongs in the
     * context folder's {@code FIELDS.md}, which Hephaestus reads on demand. The tool descriptions are sent with every call
     * too, and this budget does not count them.
     */
    @Test
    void shouldKeepTheSystemPromptWithinItsBudget() {
        assertThat(ConversationTurnContexts.SYSTEM_PROMPT.getBytes(StandardCharsets.UTF_8).length)
                .as("system prompt bytes")
                .isLessThanOrEqualTo(24 * 1024);
    }

    /** The loop stops sending an answer that readers would drop; both sides hold the one limit. */
    @Test
    void shouldStopThePartialAnswerAtTheLengthReadersKeep() throws Exception {
        String protocol =
                new ClassPathResource("agent/conversation-host-protocol.js").getContentAsString(StandardCharsets.UTF_8);
        Matcher limit = Pattern.compile("MAX_PARTIAL_CHARS = ([0-9 *]+);").matcher(protocol);
        assertThat(limit.find())
                .as("conversation-host-protocol.js declares MAX_PARTIAL_CHARS")
                .isTrue();
        long chars = 1;
        Matcher factor = Pattern.compile("[0-9]+").matcher(limit.group(1));
        while (factor.find()) {
            chars *= Long.parseLong(factor.group());
        }

        assertThat(chars).isEqualTo(ConversationTurnProgress.MAX_SNAPSHOT_CHARS);
    }

    /** The worker logs exactly the kinds of failure the host names; a kind only one side knows is lost. */
    @Test
    void shouldKnowEveryKindOfFailureWhenTheHostNamesIt() throws Exception {
        String protocol =
                new ClassPathResource("agent/conversation-host-protocol.js").getContentAsString(StandardCharsets.UTF_8);
        int start = protocol.indexOf("FAILURE_DETAILS = [");
        assertThat(start)
                .as("conversation-host-protocol.js declares FAILURE_DETAILS")
                .isNotNegative();
        String list = protocol.substring(start, protocol.indexOf("];", start));
        Set<String> named = new TreeSet<>();
        Matcher kind = Pattern.compile("\"([a-z_]+)\"").matcher(list);
        while (kind.find()) {
            named.add(kind.group(1));
        }

        assertThat(named).isEqualTo(new TreeSet<>(ConversationTurnController.FAILURE_DETAILS));
    }
}
