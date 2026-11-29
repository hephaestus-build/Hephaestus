package de.tum.cit.aet.hephaestus.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException.Reason;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** What the reader refuses of a draft, whatever indexer read it, so that nothing is stored in part. */
class SubmittedDraftReaderTest extends BaseUnitTest {

    private static final ItemKind BOARD = new ItemKind("team.board");

    /** An indexer that answers with the given index, or refuses. */
    private record Answering(Set<ItemKind> kinds, SnapshotIndex index) implements SnapshotIndexer {
        @Override
        public String normalizer() {
            return "fixture/3";
        }

        @Override
        public SnapshotIndex index(byte[] normalized) {
            if (normalized.length == 0) throw new SnapshotRefusedException(SnapshotRefusal.UNKNOWN_FIELD);
            return index;
        }
    }

    private static SnapshotIndex.Element element(String id, @Nullable String parent) {
        return new SnapshotIndex.Element(id, "board.note", "Note", parent, List.of("line"));
    }

    private static SubmittedDraftReader reader(SnapshotIndex.Element... elements) {
        return new SubmittedDraftReader(
                List.of(new Answering(Set.of(BOARD), new SnapshotIndex(List.of(elements), List.of()))));
    }

    private static Draft draft(@Nullable String title, @Nullable Note note, @Nullable String link) {
        return new Draft(
                null,
                BOARD,
                "fixture/3",
                "{}".getBytes(StandardCharsets.UTF_8),
                title,
                note,
                link == null ? null : URI.create(link));
    }

    @Test
    void shouldReadWhatASubmissionStoresWhenTheDraftIsComplete() {
        var reading = reader(element("a", null), element("b", "a"))
                .read(draft(
                        "  Cup return  ",
                        new Note("We changed the kiosk step.\nSee the map.", true),
                        "https://www.figma.com/board/abc/Cups?node-id=12-4"));

        assertThat(reading.title()).isEqualTo("Cup return");
        assertThat(reading.note()).isEqualTo(new Note("We changed the kiosk step.\nSee the map.", true));
        assertThat(reading.liveLink()).hasToString("https://www.figma.com/board/abc/Cups?node-id=12-4");
        assertThat(reading.normalizerId()).isEqualTo("fixture");
        assertThat(reading.normalizerVersion()).isEqualTo(3);
        assertThat(reading.elements()).extracting(SnapshotIndex.Element::id).containsExactly("a", "b");
    }

    /** A space that the database counts as blank must not reach its check. */
    @ParameterizedTest
    @MethodSource("blankTexts")
    void shouldReadNoTitleAndNoNoteWhenTheyAreBlank(String blank) {
        var reading = reader(element("a", null)).read(draft(blank, new Note(blank, true), null));

        assertThat(reading.title()).isNull();
        assertThat(reading.note()).isNull();
    }

    static Stream<String> blankTexts() {
        return Stream.of("", "   ", "\n\t", "   ", "\u0085", "　");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unstorableInput")
    void shouldRefuseTheDraftWhenATitleANoteOrALinkCannotBeStored(String name, Draft draft) {
        assertRefused(() -> reader(element("a", null)).read(draft), Reason.INVALID_INPUT, null);
    }

    static Stream<Arguments> unstorableInput() {
        return Stream.of(
                Arguments.of("a title over 200 characters", draft("x".repeat(201), null, null)),
                Arguments.of("a title on two lines", draft("Cup\nreturn", null, null)),
                Arguments.of("a title with a NUL", draft("Cup\u0000return", null, null)),
                Arguments.of("a note over 10,000 characters", draft(null, new Note("x".repeat(10_001), false), null)),
                Arguments.of("a note with a NUL", draft(null, new Note("a\u0000b", false), null)),
                Arguments.of("a note with half a character", draft(null, new Note("a\uD83Db", false), null)),
                Arguments.of("an http link", draft(null, null, "http://www.figma.com/board/abc")),
                Arguments.of("a link without a host", draft(null, null, "https:board")),
                Arguments.of("a link with a user name", draft(null, null, "https://ada@www.figma.com/board/abc")),
                Arguments.of("a link with a fragment", draft(null, null, "https://www.figma.com/board/abc#x")),
                Arguments.of("a link with a share token", draft(null, null, "https://www.figma.com/board/abc?t=9f")),
                Arguments.of(
                        "a node link with a share token",
                        draft(null, null, "https://www.figma.com/board/abc?node-id=1-2&t=9f")),
                Arguments.of("a link over 2,048 characters", draft(null, null, "https://x.test/" + "a".repeat(2040))));
    }

    @Test
    void shouldTakeATitleAndANoteAtTheirLimitsWhenEachCharacterIsOneCodePoint() {
        var emoji = "🚀";

        var reading = reader(element("a", null))
                .read(draft(emoji.repeat(200), new Note(emoji.repeat(10_000), false), null));

        assertThat(reading.title()).isEqualTo(emoji.repeat(200));
        assertThat(reading.note()).isNotNull();
    }

    @Test
    void shouldCutALongLabelByCharactersWhenAnIndexerGivesOne() {
        var emoji = "🚀";
        var named = new SnapshotIndex.Element("a", "board.note", emoji.repeat(600), null, List.of("line"));

        assertThat(reader(named).read(draft(null, null, null)).elements())
                .extracting(SnapshotIndex.Element::label)
                .containsExactly(emoji.repeat(499) + "…");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableElements")
    void shouldRefuseTheWholeDocumentWhenItsElementsCannotBeStored(
            String name, List<SnapshotIndex.Element> elements, SnapshotRefusal refusal) {
        var reader = reader(elements.toArray(SnapshotIndex.Element[]::new));

        assertRefused(() -> reader.read(draft(null, null, null)), Reason.DOCUMENT_REFUSED, refusal);
    }

    static Stream<Arguments> unreadableElements() {
        var many = new ArrayList<SnapshotIndex.Element>();
        for (int i = 0; i <= SubmittedDraftReader.MAX_ELEMENTS; i++) many.add(element("e" + i, null));
        var half = "x".repeat(SubmittedDraftReader.MAX_ELEMENT_BYTES);
        var large = new ArrayList<SnapshotIndex.Element>();
        for (int i = 0; i < 5; i++)
            large.add(new SnapshotIndex.Element("l" + i, "board.note", "Large", null, List.of(half)));
        return Stream.of(
                Arguments.of("over 5,000 elements", many, SnapshotRefusal.TOO_LARGE),
                Arguments.of(
                        "an element over 2 MiB",
                        List.of(new SnapshotIndex.Element("a", "board.note", "A", null, List.of(half, "x"))),
                        SnapshotRefusal.TOO_LARGE),
                Arguments.of("elements that add up to over 8 MiB", large, SnapshotRefusal.TOO_LARGE),
                Arguments.of(
                        "two elements below each other",
                        List.of(element("a", "b"), element("b", "a")),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a NUL in an element's text",
                        List.of(new SnapshotIndex.Element("a", "board.note", "A", null, List.of("a\u0000"))),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "half a character in a label",
                        List.of(new SnapshotIndex.Element("a", "board.note", "\uDE80", null, List.of("a"))),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a kind over 64 characters",
                        List.of(new SnapshotIndex.Element("a", "k".repeat(65), "A", null, List.of("a"))),
                        SnapshotRefusal.MALFORMED));
    }

    @Test
    void shouldRefuseWorkThatHoldsNoElement() {
        assertRefused(() -> reader().read(draft(null, null, null)), Reason.INVALID_INPUT, null);
    }

    @Test
    void shouldNameTheIndexersCodeWhenItRefusesTheDocument() {
        var empty = new Draft(null, BOARD, "fixture/3", new byte[0], null, null, null);

        assertRefused(
                () -> reader(element("a", null)).read(empty), Reason.DOCUMENT_REFUSED, SnapshotRefusal.UNKNOWN_FIELD);
    }

    @Test
    void shouldRefuseADocumentOverTwoMegabytesBeforeAnIndexerReadsIt() {
        var large = new Draft(
                null,
                BOARD,
                "fixture/3",
                new byte[SubmittedDraftReader.MAX_DOCUMENT_BYTES + 1],
                null,
                null,
                null);

        assertRefused(() -> reader(element("a", null)).read(large), Reason.DOCUMENT_REFUSED, SnapshotRefusal.TOO_LARGE);
    }

    @ParameterizedTest
    @MethodSource("unsupported")
    void shouldRefuseAKindThatNoIndexerReadsForThatNormalizer(String kind, String normalizer) {
        var reader = new SubmittedDraftReader(List.of(new Answering(
                Set.of(BOARD, new ItemKind("scm.issue")),
                new SnapshotIndex(List.of(element("a", null)), List.of()))));
        var draft = new Draft(null, new ItemKind(kind), normalizer, new byte[1], null, null, null);

        assertRefused(() -> reader.read(draft), Reason.UNSUPPORTED_KIND, null);
    }

    static Stream<Arguments> unsupported() {
        return Stream.of(
                Arguments.of("team.model", "fixture/3"),
                Arguments.of("team.board", "fixture/4"),
                // Only team work is submitted, whatever an indexer declares.
                Arguments.of("scm.issue", "fixture/3"));
    }

    private static void assertRefused(Runnable read, Reason reason, @Nullable SnapshotRefusal refusal) {
        assertThatThrownBy(read::run)
                .isInstanceOfSatisfying(TeamSubmissionRefusedException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(reason);
                    assertThat(refused.refusal()).isEqualTo(refusal);
                });
    }
}
