package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class ContextToolNotesTest extends BaseUnitTest {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** The fixtures' entry time, which a result without its own timestamp takes. */
    private static final String AT = "Thu 2026-10-08 07:00 UTC";

    private static ObjectNode call(String callId, String tool, ObjectNode arguments) {
        return ConversationLedgerFixtures.toolCall(ConversationLedgerFixtures.piId(), callId, tool, arguments);
    }

    private static ObjectNode result(String callId, String tool, String output) {
        return ConversationLedgerFixtures.toolResult(ConversationLedgerFixtures.piId(), callId, tool, output, false);
    }

    private static String content(JsonNode entry) {
        return entry.path("message").path("content").path(0).path("text").asString();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            read         | path    | src/App.java | [read src/App.java, read at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn and may be out of date; read it again for current data.]
            bash         | command | git log -3   | [bash `git log -3`, run at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn and may be out of date; run it again for current data.]
            load_context | path    | repo         | [load_context repo, loaded at Thu 2026-10-08 07:00 UTC. Each turn has a new context folder: load it again before you read the repository.]
            fetch_context| path    | team.json    | [fetch_context, run at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn; read the context folder for current data.]
            """)
    void shouldStoreTheNoteOfEachContextToolInsteadOfItsOutput(
            String tool, String argument, String value, String note) {
        List<JsonNode> stored = ContextToolNotes.stored(List.of(
                call("call-1", tool, NODES.objectNode().put(argument, value)),
                result("call-1", tool, "Alex wrote this private line.")));

        assertThat(content(stored.get(1))).isEqualTo(note);
        assertThat(stored.toString()).doesNotContain("Alex wrote");
    }

    @Test
    void shouldKeepOnlyTheFieldsThatPiReplaysWhenAResultCarriesDetailsAndUnknownFields() {
        ObjectNode result = result("call-1", "read", "output");
        ((ObjectNode) result.path("message"))
                .put("timestamp", 1_791_000_000_000L)
                .put("durationMs", 42)
                .put("usage", "tokens")
                .put("isError", true)
                .set("details", NODES.objectNode().put("truncation", "the full output"));
        ((ObjectNode) result.path("message"))
                .set("nestedCalls", NODES.arrayNode().add("inner output"));

        JsonNode message = ContextToolNotes.stored(
                        List.of(call("call-1", "read", NODES.objectNode().put("path", "a.txt")), result))
                .get(1)
                .path("message");

        assertThat(message.propertyNames())
                .containsExactlyInAnyOrder(
                        "role", "toolCallId", "toolName", "content", "isError", "timestamp", "durationMs");
        assertThat(message.path("isError").asBoolean()).isTrue();
        assertThat(message.path("content").path(0).path("text").asString())
                .as("the note takes the result's own time")
                .contains("read at Sat 2026-10-03 04:00 UTC.");
        assertThat(message.path("timestamp").asLong()).isEqualTo(1_791_000_000_000L);
        assertThat(message.path("durationMs").asInt()).isEqualTo(42);
        assertThat(message.toString()).doesNotContain("the full output", "inner output", "tokens");
    }

    @Test
    void shouldCutAPathAtTwoHundredCodePointsWithoutSplittingASurrogatePair() {
        String path = "a".repeat(199) + "😀" + "tail";

        String note = content(ContextToolNotes.stored(List.of(
                        call("call-1", "read", NODES.objectNode().put("path", path)), result("call-1", "read", "x")))
                .get(1));

        assertThat(note).startsWith("[read " + "a".repeat(199) + "😀…, read at " + AT);
    }

    @Test
    void shouldTakeTheCallFromTheNearestAssistantMessageWhenAnEarlierMessageUsedTheSameCallId() {
        List<JsonNode> stored = ContextToolNotes.stored(List.of(
                call("call-1", "read", NODES.objectNode().put("path", "old.txt")),
                result("call-1", "read", "old"),
                call("call-1", "read", NODES.objectNode().put("path", "new.txt")),
                result("call-1", "read", "new")));

        assertThat(content(stored.get(1))).startsWith("[read old.txt,");
        assertThat(content(stored.get(3))).startsWith("[read new.txt,");
    }

    @Test
    void shouldWriteTheNoteOfAnUnknownCallWhenTheCallIsMissingOrNamedTwice() {
        ObjectNode twice = call("call-2", "bash", NODES.objectNode().put("command", "ls"));
        ((ArrayNode) twice.path("message").path("content"))
                .addObject()
                .put("type", "toolCall")
                .put("id", "call-2")
                .put("name", "bash")
                .putObject("arguments")
                .put("command", "cat secrets");

        List<JsonNode> stored =
                ContextToolNotes.stored(List.of(result("call-1", "read", "x"), twice, result("call-2", "bash", "y")));

        assertThat(content(stored.get(0))).startsWith("[read an earlier path, read at " + AT);
        assertThat(content(stored.get(2))).startsWith("[bash ``, run at " + AT);
    }

    @Test
    void shouldStoreAReplacementWithoutTheAgentsTextAndKeepANullReplacement() {
        ObjectNode replacing =
                NODES.objectNode().put("type", "context_edit").put("id", "e1").put("targetId", "r1");
        replacing
                .putObject("replacement")
                .putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", "output");
        ObjectNode omitting =
                NODES.objectNode().put("type", "context_edit").put("id", "e2").put("targetId", "r2");
        omitting.putNull("replacement");

        List<JsonNode> stored = ContextToolNotes.stored(List.of(replacing, omitting));

        assertThat(stored.get(0)
                        .path("replacement")
                        .path("content")
                        .path(0)
                        .path("text")
                        .asString())
                .isEqualTo(ContextToolNotes.STORED_REPLACEMENT);
        assertThat(stored.get(1).path("replacement").isNull()).isTrue();
    }

    /** A summary after the question can quote what a tool returned in the turn. One before it read stored entries only. */
    @Test
    void shouldStoreOnlyTheSummariesThatCameBeforeTheQuestion() {
        ObjectNode before = ConversationLedgerFixtures.compaction("s1", "Earlier talk.", "kept");
        ObjectNode question = ConversationLedgerFixtures.user("q", "Who reviews this?");
        ObjectNode call = call("call-1", "bash", NODES.objectNode().put("command", "cat team.md"));
        ObjectNode during = ConversationLedgerFixtures.compaction("s2", "Alex is on leave until May.", "q");
        ObjectNode again = ConversationLedgerFixtures.compaction("s3", "Alex is still on leave.", "q");
        ObjectNode answer = ConversationLedgerFixtures.answer("a", "Sam does.");

        List<JsonNode> stored = ContextToolNotes.stored(List.of(
                before,
                question,
                call,
                result("call-1", "bash", "Alex is on leave until May."),
                during,
                again,
                answer));

        assertThat(stored).hasSize(5).startsWith(before, question, call).endsWith(answer);
        assertThat(stored.toString()).doesNotContain("on leave");
    }

    @Test
    void shouldKeepEverySummaryWhenTheAttemptEndedBeforeItsQuestion() {
        List<JsonNode> appended = List.of(
                ConversationLedgerFixtures.thinkingLevel("t"),
                ConversationLedgerFixtures.compaction("s1", "Earlier talk.", "kept"));

        assertThat(ContextToolNotes.stored(appended)).isEqualTo(appended);
    }

    /** The usage counted the shortened conversation. Pi would trust it and send the longer replayed path whole. */
    @Test
    void shouldZeroTheUsageOfEachAnswerThatFollowsASummaryThatIsNotStored() {
        ObjectNode searching = withUsage(call("call-1", "search_conversation", NODES.objectNode()), 30_000);
        ObjectNode cut = withUsage(ConversationLedgerFixtures.answer("a", "A long answer"), 5_000);
        ((ObjectNode) cut.path("message")).put("stopReason", "length");

        List<JsonNode> stored = ContextToolNotes.stored(List.of(
                ConversationLedgerFixtures.compaction("s1", "Earlier talk.", "kept"),
                ConversationLedgerFixtures.user("q", "Question"),
                searching,
                result("call-1", "search_conversation", "One message."),
                ConversationLedgerFixtures.compaction("s2", "Shortened.", "q"),
                cut));

        assertThat(stored).hasSize(5).contains(searching);
        JsonNode answer = stored.getLast().path("message");
        assertThat(answer.path("usage").path("input").asInt()).isZero();
        assertThat(answer.path("usage").path("totalTokens").asInt()).isZero();
        assertThat(answer.path("stopReason").asString())
                .as("Pi drops an answer cut at the limit whose output count is below the limit")
                .isEqualTo("stop");
        assertThat(content(stored.getLast())).isEqualTo("A long answer");
    }

    @Test
    void shouldLeaveEveryOtherEntryUnchanged() {
        List<JsonNode> appended = List.of(
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "An answer"),
                result("call-1", "search_conversation", "One message."),
                result("call-2", "show_feedback", "Shown"));

        assertThat(ContextToolNotes.stored(appended)).isEqualTo(appended);
    }

    @Test
    void shouldRenderAResultStoredWithItsOutputAsTheNoteThatTheServerWouldStore() {
        ObjectNode call = call("call-1", "bash", NODES.objectNode().put("command", "cat notes.md"));
        ObjectNode raw = result("call-1", "bash", "Sam's notes");
        ObjectNode edit = NODES.objectNode()
                .put("type", "context_edit")
                .put("id", "edit")
                .put("targetId", raw.path("id").asString());
        edit.putObject("replacement")
                .putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", "agent note");

        List<ObjectNode> rendered = ContextToolNotes.rendered(List.of(call, raw, edit), Set.of());

        ObjectNode stored =
                (ObjectNode) ContextToolNotes.stored(List.of(call, raw)).get(1);
        String note = content(stored);
        assertThat(content(rendered.get(1))).isEqualTo(note);
        assertThat(rendered.get(2)
                        .path("replacement")
                        .path("content")
                        .path(0)
                        .path("text")
                        .asString())
                .isEqualTo(note);
        assertThat(rendered.toString()).doesNotContain("Sam's notes", "agent note");
        assertThat(ContextToolNotes.rendered(List.of(call, stored), Set.of()).toString())
                .as("a stored note renders as the same bytes")
                .isEqualTo(List.of(call, stored).toString());
    }

    @Test
    void shouldRenderAReplacementOfARedactedResultAsTheRedactionLeftIt() {
        ObjectNode call = call("call-1", "bash", NODES.objectNode().put("command", "cat secrets.txt"));
        ObjectNode redacted = result("call-1", "bash", ConversationRedaction.ERASED);
        ObjectNode edit = NODES.objectNode()
                .put("type", "context_edit")
                .put("id", "edit")
                .put("targetId", redacted.path("id").asString());
        edit.putObject("replacement")
                .putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", "[bash `cat secrets.txt`, an agent's own note]");

        List<ObjectNode> rendered = ContextToolNotes.rendered(
                List.of(call, redacted, edit), Set.of(redacted.path("id").asString()));

        assertThat(rendered.get(1)).isEqualTo(redacted);
        assertThat(rendered.get(2)
                        .path("replacement")
                        .path("content")
                        .path(0)
                        .path("text")
                        .asString())
                .isEqualTo(ConversationRedaction.ERASED);
    }

    /** A usage that counted outputs, which the path now shows as notes, would make Pi compact a short path and fail. */
    @Test
    void shouldZeroTheUsageOfEachAnswerThatFollowsAContextResultInItsTurn() {
        ObjectNode question = ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "Question");
        ObjectNode calling = withUsage(call("call-1", "read", NODES.objectNode().put("path", "big.log")), 1_000);
        ObjectNode answer =
                withUsage(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "It failed."), 90_000);
        ObjectNode next = ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "And now?");
        ObjectNode later =
                withUsage(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fixed."), 2_000);

        List<ObjectNode> rendered = ContextToolNotes.rendered(
                List.of(question, calling, result("call-1", "read", "x".repeat(300_000)), answer, next, later),
                Set.of());

        assertThat(rendered.get(1).path("message").path("usage").path("input").asInt())
                .as("the call came before the read")
                .isEqualTo(1_000);
        JsonNode zeroed = rendered.get(3).path("message").path("usage");
        assertThat(zeroed.path("input").asInt()).isZero();
        assertThat(zeroed.path("totalTokens").asInt()).isZero();
        assertThat(zeroed.path("cost").path("total").asDouble()).isZero();
        assertThat(rendered.get(5).path("message").path("usage").path("input").asInt())
                .as("a later turn's usage counted the notes")
                .isEqualTo(2_000);
    }

    /** Pi drops a stored answer cut at the output limit whose output count is below the limit, as a zero count is. */
    @Test
    void shouldReplayAnAnswerCutAtTheOutputLimitAsStoppedWhenItsUsageIsZeroed() {
        ObjectNode calling = withUsage(call("call-1", "read", NODES.objectNode().put("path", "INDEX.md")), 1_000);
        ObjectNode cut =
                withUsage(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "A long answer"), 9_000);
        ((ObjectNode) cut.path("message")).put("stopReason", "length");
        ObjectNode untouched =
                withUsage(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Cut"), 10);
        ((ObjectNode) untouched.path("message")).put("stopReason", "length");

        List<ObjectNode> rendered = ContextToolNotes.rendered(
                List.of(untouched, calling, result("call-1", "read", "index"), cut), Set.of());

        assertThat(rendered.get(3).path("message").path("stopReason").asString())
                .isEqualTo("stop");
        assertThat(rendered.getFirst().path("message").path("stopReason").asString())
                .as("an answer whose usage stays keeps its stop reason")
                .isEqualTo("length");
    }

    private static ObjectNode withUsage(ObjectNode assistant, int input) {
        ObjectNode usage = ((ObjectNode) assistant.path("message")).putObject("usage");
        usage.put("input", input).put("output", 10).put("totalTokens", input + 10);
        usage.putObject("cost").put("total", 0.5);
        return assistant;
    }

    @Test
    void shouldRenderARedactedResultAsTheRedactionLeftIt() {
        ObjectNode redacted = result("call-1", "read", ConversationRedaction.ERASED);

        List<ObjectNode> rendered = ContextToolNotes.rendered(
                List.of(redacted), Set.of(redacted.path("id").asString()));

        assertThat(rendered).containsExactly(redacted);
    }
}
