package de.tum.cit.aet.hephaestus.work.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository.MainDocument;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository.SnapshotLine;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** What the team source makes of stored rows that a submission does not write today. */
class TeamItemSourceTest extends BaseUnitTest {

    private static final long WORKSPACE = 7;
    private static final long TEAM_ITEM = 11;
    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final UUID VERSION = UUID.fromString("0b6cf3a5-3e4e-4c3f-9d0a-6d2f1b8e1c11");

    private final TeamItemVersionRepository versions = mock(TeamItemVersionRepository.class);
    private final SnapshotIndexer indexer = mock(SnapshotIndexer.class);
    private TeamItemSource source;
    private ItemSnapshot pinned;

    private record Line(
            String getSnapshotKey,
            String getRole,
            String getLimitations,
            @Nullable String getExtent,
            @Nullable String getText,
            @Nullable Integer getFirstLine,
            @Nullable Integer getLastLine,
            @Nullable String getElementId)
            implements SnapshotLine {

        Line(
                String key,
                String role,
                String limitations,
                @Nullable String text,
                @Nullable Integer firstLine,
                @Nullable Integer lastLine) {
            this(key, role, limitations, text, firstLine, lastLine, null);
        }

        Line(
                String key,
                String role,
                String limitations,
                @Nullable String text,
                @Nullable Integer firstLine,
                @Nullable Integer lastLine,
                @Nullable String elementId) {
            this(key, role, limitations, null, text, firstLine, lastLine, elementId);
        }
    }

    /** The stored main document of a Figma board, as the repository reads it. */
    private static final class Document implements MainDocument {
        private final byte[] document;

        Document(byte[] document) {
            this.document = document;
        }

        @Override
        public String getNormalizerId() {
            return "figma-selection";
        }

        @Override
        public int getNormalizerVersion() {
            return 1;
        }

        @Override
        public byte[] getDocument() {
            return document;
        }
    }

    @BeforeEach
    void setUp() {
        lenient().when(indexer.normalizer()).thenReturn("figma-selection/1");
        lenient().when(indexer.kinds()).thenReturn(Set.of(BOARD));
        source = new TeamItemSource(
                versions, List.of(indexer), JsonMapper.builder().build(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var item = new ItemRef(WORKSPACE, 3, BOARD, TEAM_ITEM, null, null);
        when(versions.findAvailableSequence(WORKSPACE, TEAM_ITEM, "team.board", VERSION))
                .thenReturn(Optional.of(1));
        pinned = source.pin(item, new ItemVersion(VERSION.toString(), null));
    }

    @Test
    void shouldGiveTheElementsSourceNoFileWhenTheMainSnapshotHasNoElements() {
        stored(new Line("main", "MAIN", "[]", null, null, null));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.stateOverrides())
                .isEqualTo(Map.of(
                        TeamItemSource.ELEMENTS,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.EMPTY_NOT_VALID)));
    }

    /** A version from before the field, or from an editor that does not send it, never reads as the whole page. */
    @ParameterizedTest
    @CsvSource({",NOT_KNOWN", "WHOLE_PAGE,WHOLE_PAGE", "PART_OF_PAGE,PART_OF_PAGE"})
    void shouldSayHowMuchOfThePageTheVersionHoldsOrThatItIsNotKnown(@Nullable String stored, SourceExtent said) {
        stored(new Line("main", "MAIN", "[]", stored, "Board", 1, 1, "8:1"));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.stateOverrides().get(TeamItemSource.ELEMENTS))
                .isInstanceOfSatisfying(
                        SourceCaptureState.Available.class,
                        state -> assertThat(state.extent()).isEqualTo(said));
    }

    @Test
    void shouldRefuseStoredLinesWithAGapRatherThanMoveACitation() {
        stored(new Line("main", "MAIN", "[]", "First", 1, 1), new Line("main", "MAIN", "[]", "Third", 3, 3));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldRefuseAnElementWhoseTextHasMoreLinesThanItsStoredRange() {
        stored(new Line("main", "MAIN", "[]", "First\nSecond", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldStageEachSupportingSnapshotUnderItsKey() {
        stored(
                new Line("main", "MAIN", "[]", "Board", 1, 1),
                new Line("research", "SUPPORTING", "[]", "Interview notes\nSecond line", 1, 2));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.SUPPORTING, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/supporting/research.txt");
        assertThat(capture.citableTexts())
                .singleElement()
                .satisfies(text -> assertThat(text.path()).isEqualTo("context/supporting/research.txt"));
    }

    @Test
    void shouldRefuseASnapshotKeyThatCannotNameAFile() {
        stored(new Line("../main", "MAIN", "[]", "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldRefuseAVersionWithTwoMainSnapshotsAsAnInvalidStoredRecord() {
        stored(new Line("main", "MAIN", "[]", "Board", 1, 1), new Line("other", "MAIN", "[]", "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[{}]", "[{\"code\": \" \"}]", "not json"})
    void shouldRefuseStoredLimitationsThatDoNotReadAsAnInvalidStoredRecord(String limitations) {
        stored(new Line("main", "MAIN", limitations, "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldNotReadASupportingSnapshotWhenOnlyTheElementsSourceIsCaptured() {
        stored(
                new Line("main", "MAIN", "[]", "Board", 1, 1),
                new Line("../research", "SUPPORTING", "not json", "Notes", 1, 1));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/snapshot/main.txt");
    }

    /**
     * The board is staged beside the text for scripts, each element with its own lines in that text. It is marked as
     * derived, and no citable text names it, so a review cites the text alone.
     */
    @Test
    void shouldStageTheBoardForScriptsWithEachElementsLinesInTheText() {
        storedBoard(new SnapshotBoard(
                List.of(
                        new SnapshotBoard.Table("8:1", null, 1, 1, true, false),
                        new SnapshotBoard.Cell("8:1/0/0", "8:1", 0, 0, "Use"),
                        new SnapshotBoard.Note("8:2", "sticky", null, "Refunds", "8:1/0/0", List.of()),
                        new SnapshotBoard.Connector(
                                "8:3",
                                null,
                                "",
                                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "8:2"),
                                new SnapshotBoard.End(SnapshotBoard.EndKind.FREE, null))),
                List.of(new SnapshotIndex.Limitation("HIDDEN", 1))));
        stored(
                new Line("main", "MAIN", "[]", "Table, 1 row × 1 column", 1, 1, "8:1"),
                new Line("main", "MAIN", "[]", "Row 1, column 1: Use", 2, 2, "8:1/0/0"),
                new Line("main", "MAIN", "[]", "Sticky note in Use: Refunds", 3, 3, "8:2"),
                new Line("main", "MAIN", "[]", "Connector from “Refunds” to nothing", 4, 4, "8:3"));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/snapshot/main.txt", TeamItemSource.BOARD_PATH);
        assertThat(capture.derivedForScripts()).containsExactly(TeamItemSource.BOARD_PATH);
        assertThat(capture.citableTexts())
                .singleElement()
                .satisfies(text -> assertThat(text.path()).isEqualTo("context/snapshot/main.txt"));
        var board = JsonMapper.builder().build().readTree(capture.files().get(TeamItemSource.BOARD_PATH));
        assertThat(board.path("text").stringValue()).isEqualTo("snapshot/main.txt");
        assertThat(board.path("elements").get(1).toString())
                .isEqualTo("{\"id\":\"8:1/0/0\",\"parent\":\"8:1\",\"firstLine\":2,\"lastLine\":2,"
                        + "\"kind\":\"cell\",\"row\":0,\"column\":0,\"text\":\"Use\"}");
        assertThat(board.path("elements").get(2).toString())
                .isEqualTo("{\"id\":\"8:2\",\"parent\":null,\"firstLine\":3,\"lastLine\":3,"
                        + "\"kind\":\"sticky\",\"text\":\"Refunds\",\"cell\":\"8:1/0/0\",\"tables\":[]}");
        assertThat(board.path("elements").get(3).toString())
                .isEqualTo("{\"id\":\"8:3\",\"parent\":null,\"firstLine\":4,\"lastLine\":4,"
                        + "\"kind\":\"connector\",\"text\":\"\",\"from\":{\"end\":\"element\",\"element\":\"8:2\"},"
                        + "\"to\":{\"end\":\"free\"}}");
        assertThat(board.path("limitations").toString()).isEqualTo("[{\"code\":\"HIDDEN\",\"count\":1}]");
    }

    /** A board element without stored lines of its own could only be cited at the wrong line, so nothing is staged. */
    @Test
    void shouldRefuseABoardElementWithoutStoredLinesAsAnInvalidStoredRecord() {
        storedBoard(new SnapshotBoard(
                List.of(
                        new SnapshotBoard.Note("8:2", "sticky", null, "Refunds", null, List.of()),
                        new SnapshotBoard.Note("8:4", "sticky", null, "Deposit", null, List.of())),
                List.of()));
        stored(new Line("main", "MAIN", "[]", "Sticky note: Refunds", 1, 1, "8:2"));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    /** A document that its indexer no longer reads still gives the review its text, and a script no board. */
    @Test
    void shouldStageNoBoardWhenTheIndexerRefusesTheStoredDocument() {
        byte[] document = storedDocument();
        when(indexer.board(document)).thenThrow(new SnapshotRefusedException(SnapshotRefusal.MALFORMED));
        stored(new Line("main", "MAIN", "[]", "Sticky note: Refunds", 1, 1, "8:2"));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/snapshot/main.txt");
        assertThat(capture.derivedForScripts()).isEmpty();
    }

    private void storedBoard(SnapshotBoard board) {
        byte[] document = storedDocument();
        when(indexer.board(document)).thenReturn(Optional.of(board));
    }

    private byte[] storedDocument() {
        byte[] document = "{}".getBytes(StandardCharsets.UTF_8);
        when(versions.findAvailableMainDocument(WORKSPACE, TEAM_ITEM, "team.board", VERSION))
                .thenReturn(Optional.of(new Document(document)));
        return document;
    }

    private void stored(Line... lines) {
        when(versions.findAvailableSnapshotLines(WORKSPACE, TEAM_ITEM, "team.board", VERSION))
                .thenReturn(List.of(lines));
    }

    /** A stored snapshot that Hephaestus wrote itself and cannot read: no retry passes, so the code says so. */
    private static void assertStoredRecordInvalid(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }
}
