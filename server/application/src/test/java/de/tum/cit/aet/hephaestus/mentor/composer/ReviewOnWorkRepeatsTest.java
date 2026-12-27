package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackRepairStatus;
import de.tum.cit.aet.hephaestus.delivery.spi.NoteThreadState;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A repeat is found by the problem, and the draft still stands: two line notes of the draft that cite the same problem,
 * or an entry that cites a problem that an open note of an earlier review on the work still raises.
 */
@Tag("unit")
public class ReviewOnWorkRepeatsTest {
    private static final JsonMapper MAPPER = new JsonMapper();
    private static final JsonNode LINE = MAPPER.createObjectNode().put("anchorable", true);
    private static final String WORK_URL = "https://github.com/acme/app/pull/7";
    private static final String DROPPED = "key:dropped-failure";
    private static final Map<String, Evidence.Result> RESULTS = Map.of(
            "r1",
            new Evidence.Result(
                    "handles-errors",
                    false,
                    "NOT_MET",
                    List.of(
                            new Evidence.Problem("p1", List.of(LINE, LINE), DROPPED),
                            new Evidence.Problem("p2", List.of(LINE), "scheme-1:" + "a".repeat(64)),
                            new Evidence.Problem("p3", List.of(LINE), null)),
                    List.of()));
    private static final String FIRST =
            "The new catch returns null and records nothing. Record or rethrow the failure so it stays visible.";
    private static final String EARLIER = "This catch hides the failure. Record it so the cause is not lost.";

    @Test
    void shouldListALineNoteThatCitesAProblemThatAnEarlierNoteCitesWithoutRefusingTheDraft() {
        var draft = draft();
        note(draft, "p1", 0, FIRST);
        note(draft, "p2", 0, "This branch drops the error code. Pass it on so the caller can tell the failures apart.");
        note(draft, "p1", 1, "The retry swallows the same failure. Record it here too so the cause is not lost.");

        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(read.errors()).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), List.of(), RESULTS))
                .containsExactly(new ReviewOnWork.Repeat("inline #3", List.of("p1"), "inline #1", null, FIRST));
    }

    @Test
    void shouldListNoRepeatWhenEachNoteCitesItsOwnProblemAndTheSummaryCitesThemAll() {
        var draft = draft();
        summary(draft, "p1", "p2");
        note(draft, "p1", 0, FIRST);
        note(draft, "p2", 0, "This branch drops the error code. Pass it on so the caller can tell the failures apart.");

        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(read.errors()).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), List.of(), RESULTS))
                .isEmpty();
    }

    @Test
    void shouldListTheSummaryAndALineNoteWhenAStandingEarlierNoteCitesTheirProblem() {
        var history = history();
        var open = entry(history, false);
        copy(open, "POSTED", false, cite("handles-errors", DROPPED));
        var draft = draft();
        summary(draft, "p1");
        note(draft, "p1", 0, FIRST);

        var earlier = earlierNotes(history);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        var note = new ReviewOnWork.EarlierNote(
                "src/App.java",
                15,
                15,
                WORK_URL + "#discussion_r1",
                EARLIER,
                Set.of(new ReviewOnWork.Cite("handles-errors", DROPPED)),
                false);
        assertThat(earlier).containsExactly(note);
        assertThat(read.errors()).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlier, RESULTS))
                .containsExactly(
                        new ReviewOnWork.Repeat("summary", List.of("p1"), null, note, EARLIER),
                        new ReviewOnWork.Repeat("inline #1", List.of("p1"), null, note, EARLIER));
    }

    /**
     * The mirror of the provider holds no thread for the earlier note, so whether a person resolved it is unknown: the
     * receipt says the note raised the problem, never that it still raises it.
     */
    @Test
    void shouldSayTheEarlierNoteRaisedTheProblemWhenItsThreadStateIsUnknown() {
        var history = history();
        copy(entry(history, false), "POSTED", false, cite("handles-errors", DROPPED));
        var draft = draft();
        note(draft, "p1", 0, FIRST);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        var receipt = MAPPER.readTree(CompositionSessions.checkedReceipt(
                "draft-1",
                ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlierNotes(history), RESULTS)));

        assertThat(receipt.path("repeats")
                        .get(0)
                        .path("earlierNote")
                        .path("link")
                        .asString())
                .isEqualTo(WORK_URL + "#discussion_r1");
        assertThat(receipt.path("repeats")
                        .get(0)
                        .path("earlierNote")
                        .path("thread")
                        .asString())
                .isEqualTo("UNKNOWN");
        assertThat(receipt.path("next").asString())
                .contains("an earlier note on this work raised")
                .contains("whether a person resolved that note's thread is not known")
                .doesNotContain("was open")
                .doesNotContain("still raises");
    }

    @Test
    void shouldSayTheEarlierNotesThreadWasOpenWhenTheMirrorHeldItOpen() {
        var history = history();
        copy(entry(history, false), "POSTED", false, cite("handles-errors", DROPPED), "OPEN");
        var draft = draft();
        note(draft, "p1", 0, FIRST);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        var receipt = MAPPER.readTree(CompositionSessions.checkedReceipt(
                "draft-1",
                ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlierNotes(history), RESULTS)));

        assertThat(receipt.path("repeats")
                        .get(0)
                        .path("earlierNote")
                        .path("thread")
                        .asString())
                .isEqualTo("OPEN");
        assertThat(receipt.path("next").asString())
                .contains("that note's thread was open in Hephaestus's mirror of the provider when this was read")
                .doesNotContain("not known")
                .doesNotContain("still raises");
    }

    @Test
    void shouldNotCountAnEarlierNoteWhoseThreadTheMirrorHoldsAsResolved() {
        var history = history();
        copy(entry(history, false), "POSTED", false, cite("handles-errors", DROPPED), "RESOLVED");
        var draft = draft();
        note(draft, "p1", 0, FIRST);

        var earlier = earlierNotes(history);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(earlier).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlier, RESULTS))
                .isEmpty();
    }

    /**
     * The readback names a later note on the work that cites the same problem by its place, link and opening words,
     * says that it raised the problem, and leaves the state as it is.
     */
    @Test
    void shouldShowAReadbackRepeatWithTheOtherNotesOpeningWordsAndNoClaimThatItStillRaisesTheProblem() {
        var copy = UUID.randomUUID();
        var problem = UUID.randomUUID();
        var status = new FeedbackRepairStatus(
                UUID.randomUUID(),
                FeedbackRepairStatus.State.READBACK,
                0,
                List.of(),
                List.of(new FeedbackRepairStatus.Repeat(
                        copy,
                        List.of(problem),
                        new FeedbackRepairStatus.OtherNote(
                                "src/App.java",
                                15,
                                15,
                                WORK_URL + "#discussion_r9",
                                EARLIER + " " + "x".repeat(200),
                                NoteThreadState.UNKNOWN))));

        var shown = MAPPER.readTree(CompositionSessions.readbackText(MAPPER, status));

        assertThat(shown.path("state").asString()).isEqualTo("READBACK");
        var repeat = shown.path("repeats").get(0);
        assertThat(repeat.path("copyId").asString()).isEqualTo(copy.toString());
        assertThat(repeat.path("otherNote").path("link").asString()).isEqualTo(WORK_URL + "#discussion_r9");
        assertThat(repeat.path("otherNote").has("body")).isFalse();
        assertThat(repeat.path("otherNote").path("quote").asString())
                .startsWith(EARLIER)
                .endsWith("…");
        assertThat(repeat.path("otherNote").path("thread").asString()).isEqualTo("UNKNOWN");
        assertThat(shown.path("repeatsNext").asString())
                .contains("another note on this work raised")
                .contains("whether a person resolved that note's thread is not known")
                .contains("edit_own")
                .doesNotContain("still raises");
    }

    @Test
    void shouldSayInTheReadbackThatTheOtherNotesThreadWasOpenWhenTheMirrorHeldItOpen() {
        var status = new FeedbackRepairStatus(
                UUID.randomUUID(),
                FeedbackRepairStatus.State.READBACK,
                0,
                List.of(),
                List.of(new FeedbackRepairStatus.Repeat(
                        UUID.randomUUID(),
                        List.of(UUID.randomUUID()),
                        new FeedbackRepairStatus.OtherNote(
                                "src/App.java", 15, 15, WORK_URL + "#discussion_r9", EARLIER, NoteThreadState.OPEN))));

        var shown = MAPPER.readTree(CompositionSessions.readbackText(MAPPER, status));

        assertThat(shown.path("repeats").get(0).path("otherNote").path("thread").asString())
                .isEqualTo("OPEN");
        assertThat(shown.path("repeatsNext").asString())
                .contains("that note's thread was open in Hephaestus's mirror of the provider")
                .doesNotContain("not known");
    }

    @Test
    void shouldShowAReadbackWithoutRepeatsAsBefore() {
        var status = new FeedbackRepairStatus(UUID.randomUUID(), FeedbackRepairStatus.State.READBACK, 0, List.of());

        var shown = MAPPER.readTree(CompositionSessions.readbackText(MAPPER, status));

        assertThat(shown.has("repeats")).isFalse();
        assertThat(shown.has("repeatsNext")).isFalse();
    }

    @Test
    void shouldShowTheModelEarlierNotesWithoutTheirLinkOrCitedProblems() {
        var history = history();
        var entry = entry(history, false);
        entry.put("id", "70000000-0000-4000-8000-000000000001");
        copy(entry, "POSTED", false, cite("handles-errors", DROPPED));

        var shown = ReviewOnWork.priorPublicFeedback(ReviewOnWork.publicHistory(history), work(), null, null);

        var note = shown.feedback().getFirst().path("notes").get(0);
        assertThat(note.path("body").asString()).isEqualTo(EARLIER);
        assertThat(note.has("externalUrl")).isFalse();
        assertThat(note.has("cites")).isFalse();
    }

    @Test
    void shouldNotCountAnEarlierNoteWhenItIsClosedAsFixedRetractedOrWithdrawn() {
        var history = history();
        copy(entry(history, false), "POSTED", true, cite("handles-errors", DROPPED));
        copy(entry(history, false), "RETRACTED", false, cite("handles-errors", DROPPED));
        copy(entry(history, true), "POSTED", false, cite("handles-errors", DROPPED));
        var draft = draft();
        note(draft, "p1", 0, FIRST);

        var earlier = earlierNotes(history);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(earlier).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlier, RESULTS))
                .isEmpty();
    }

    @Test
    void shouldNotMatchWhenTheEarlierNoteCitesTheSameKeyForAnotherPractice() {
        var history = history();
        copy(entry(history, false), "POSTED", false, cite("names-things", DROPPED));
        var draft = draft();
        note(draft, "p1", 0, FIRST);

        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlierNotes(history), RESULTS))
                .isEmpty();
    }

    @Test
    void shouldNeverMatchWhenAProblemHasNoIdentity() {
        var history = history();
        copy(entry(history, false), "POSTED", false, cite("handles-errors", DROPPED));
        copy(entry(history, false), "POSTED", false, MAPPER.createObjectNode().put("practiceSlug", "handles-errors"));
        var draft = draft();
        note(draft, "p3", 0, "This catch also drops the failure. Record it so a failing fetch can be diagnosed.");

        var earlier = earlierNotes(history);
        var read = ReviewOnWork.read(draft, RESULTS, true, Map.of());

        assertThat(earlier).hasSize(1);
        assertThat(read.errors()).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(read.review()), earlier, RESULTS))
                .isEmpty();
    }

    @Test
    void shouldQuoteTheOpeningWordsOfALongNoteOnOneLine() {
        String quote = ReviewOnWork.quote("Line one\nline two " + "x".repeat(200));

        assertThat(quote).startsWith("Line one line two x").endsWith("…").hasSizeLessThanOrEqualTo(120);
    }

    /** Run the next review against the public entry that the history integration test read. */
    public static void assertRepeatedNote(JsonNode prior, String practice, String identity) {
        var read = history();
        ((ArrayNode) read.path("history").path("feedback")).add(prior);
        String readAt = prior.path("deliveredAt").asString();
        var shown = ReviewOnWork.priorPublicFeedback(ReviewOnWork.publicHistory(read), work(), readAt, readAt);
        assertThat(shown.feedback().getFirst().path("eligibleForAlreadySaid").asBoolean())
                .isTrue();
        assertThat(shown.feedback().getFirst().path("notes").get(0).path("body").asString())
                .isEqualTo(prior.path("copies").get(0).path("body").asString());
        var results = Map.of(
                "r1",
                new Evidence.Result(
                        practice,
                        false,
                        "NOT_MET",
                        List.of(new Evidence.Problem("p1", List.of(LINE), identity)),
                        List.of()));
        var draft = draft();
        note(draft, "p1", 0, FIRST);
        var review = ReviewOnWork.read(draft, results, true, Map.of());
        assertThat(review.errors()).isEmpty();
        assertThat(ReviewOnWork.repeats(Objects.requireNonNull(review.review()), earlierNotes(read), results))
                .singleElement()
                .satisfies(repeat -> {
                    assertThat(repeat.problemIds()).containsExactly("p1");
                    assertThat(repeat.earlierNote()).isNotNull();
                });
    }

    private static ObjectNode draft() {
        var draft = MAPPER.createObjectNode();
        draft.putArray("decisions").addObject().put("resultId", "r1").put("disposition", "RAISE");
        draft.putNull("summary");
        draft.putArray("inline");
        return draft;
    }

    private static void summary(ObjectNode draft, String... problems) {
        var basedOn = draft.putObject("summary")
                .put("body", "Failures are dropped without a trace. Record them so a failing fetch can be diagnosed.")
                .putArray("basedOn");
        for (String problem : problems) basedOn.add(problem);
    }

    private static void note(ObjectNode draft, String problem, int citation, String body) {
        var note = ((ArrayNode) draft.path("inline")).addObject();
        note.putArray("basedOn").add(problem);
        note.put("body", body);
        note.putObject("anchor").put("problemId", problem).put("citationIndex", citation);
    }

    /** A public history read of this work, as the server answers it. */
    private static ObjectNode history() {
        var read = MAPPER.createObjectNode();
        var history = read.putObject("history");
        history.putObject("item").put("kind", "scm.pull_request").put("url", WORK_URL);
        history.putArray("feedback");
        return read;
    }

    private static ObjectNode entry(ObjectNode read, boolean withdrawn) {
        var entry = ((ArrayNode) read.path("history").path("feedback")).addObject();
        entry.put("destination", "ON_WORK");
        entry.put("withdrawn", withdrawn);
        entry.putArray("copies");
        return entry;
    }

    private static void copy(ObjectNode entry, String state, boolean closedAsFixed, ObjectNode cite) {
        copy(entry, state, closedAsFixed, cite, "UNKNOWN");
    }

    private static void copy(
            ObjectNode entry, String state, boolean closedAsFixed, ObjectNode cite, String threadState) {
        var copy = ((ArrayNode) entry.path("copies")).addObject();
        copy.put("kind", "LINE_NOTE");
        copy.put("body", EARLIER);
        copy.put("path", "src/App.java");
        copy.put("startLine", 15);
        copy.put("endLine", 15);
        copy.put("externalUrl", WORK_URL + "#discussion_r1");
        copy.put("state", state);
        copy.put("closedAsFixed", closedAsFixed);
        copy.put("threadState", threadState);
        copy.putArray("cites").add(cite);
    }

    private static ObjectNode cite(String practiceSlug, String identity) {
        return MAPPER.createObjectNode().put("practiceSlug", practiceSlug).put("identity", identity);
    }

    private static String work() {
        return Objects.requireNonNull(ReviewOnWork.workIdentity(
                MAPPER.getNodeFactory().stringNode("scm.pull_request"),
                MAPPER.getNodeFactory().stringNode(WORK_URL)));
    }

    private static List<ReviewOnWork.EarlierNote> earlierNotes(ObjectNode read) {
        return ReviewOnWork.earlierNotes(
                ReviewOnWork.publicHistory(read),
                ReviewOnWork.workIdentity(
                        MAPPER.getNodeFactory().stringNode("scm.pull_request"),
                        MAPPER.getNodeFactory().stringNode(WORK_URL)));
    }
}
