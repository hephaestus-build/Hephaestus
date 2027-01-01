package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class FigmaSelectionIndexerTest extends BaseUnitTest {
    private final FigmaSelectionIndexer indexer = new FigmaSelectionIndexer();

    private static String fixture() throws IOException {
        return new ClassPathResource("board-review/figma-v1.json").getContentAsString(StandardCharsets.UTF_8);
    }

    private static SnapshotIndex.Element element(String id, String kind, String label, String parent, String... text) {
        return new SnapshotIndex.Element(id, kind, label, parent, List.of(text));
    }

    @Test
    void shouldIndexEachElementWithItsLabelAndCitableLinesWhenTheDocumentIsTheFixture() throws IOException {
        var index = indexer.index(fixture().getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .containsExactly(
                        new SnapshotIndex.Element(
                                "10:1",
                                "figma.section",
                                "Section Refill journey",
                                null,
                                List.of("Section: Refill journey")),
                        element(
                                "10:2",
                                "figma.table",
                                "Table, 3 rows × 3 columns",
                                "10:1",
                                "Table, 3 rows × 3 columns"),
                        element("10:2/0/0", "figma.cell", "Row 1, column 1", "10:2", "Row 1, column 1: Phase"),
                        element("10:2/0/1", "figma.cell", "Row 1, column 2", "10:2", "Row 1, column 2: Use"),
                        element("10:2/0/2", "figma.cell", "Row 1, column 3", "10:2", "Row 1, column 3: Return"),
                        element("10:2/1/0", "figma.cell", "Row 2, column 1", "10:2", "Row 2, column 1: Gains"),
                        element(
                                "10:2/1/1",
                                "figma.cell",
                                "Gains × Use",
                                "10:2",
                                "Gains × Use: Refunds arrive the same day"),
                        element(
                                "10:2/1/2",
                                "figma.cell",
                                "Gains × Return",
                                "10:2",
                                "Gains × Return: Fewer cups in park bins"),
                        element("10:2/2/0", "figma.cell", "Row 3, column 1", "10:2", "Row 3, column 1: Wider impact"),
                        element("10:2/2/1", "figma.cell", "Wider impact × Use", "10:2", "Wider impact × Use: (empty)"),
                        element(
                                "10:2/2/2",
                                "figma.cell",
                                "Wider impact × Return",
                                "10:2",
                                "Wider impact × Return: Less waste at events"),
                        element(
                                "10:3",
                                "figma.sticky",
                                "Sticky note",
                                "10:1",
                                "Sticky note: Kiosk staff refill cups",
                                "Sticky note: without a queue"),
                        element("10:4", "figma.shape", "Shape", "10:1", "Shape: Deposit machine"),
                        element(
                                "10:5",
                                "figma.connector",
                                "Connector “returns cup to”",
                                "10:1",
                                "Connector “returns cup to” from “Kiosk staff refill cups” to “Deposit machine”"),
                        element(
                                "10:6",
                                "figma.connector",
                                "Connector",
                                "10:1",
                                "Connector from “Deposit machine” to nothing in the selection"),
                        element("10:9", "figma.text", "Text", "10:1", "Text: " + FigmaText.EMPTY));
        assertThat(index.limitations())
                .containsExactly(
                        new SnapshotIndex.Limitation("HIDDEN", 1), new SnapshotIndex.Limitation("NOT_CAPTURED", 1));
        assertThat(indexer.index(fixture().getBytes(StandardCharsets.UTF_8))).isEqualTo(index);
    }

    /**
     * The board holds what the document says and no more: a connector end the document names as attached to nothing is
     * free, and a null end it does not name stays outside the board.
     */
    @Test
    void shouldReadTheBoardAsTypedRecordsWhenTheDocumentIsTheFixture() throws IOException {
        var board = indexer.board(fixture().getBytes(StandardCharsets.UTF_8)).orElseThrow();

        assertThat(board.elements())
                .hasSize(16)
                .startsWith(
                        new SnapshotBoard.Section("10:1", null, "Refill journey"),
                        new SnapshotBoard.Table("10:2", "10:1", 3, 3, true, true),
                        new SnapshotBoard.Cell("10:2/0/0", "10:2", 0, 0, "Phase"))
                .contains(
                        new SnapshotBoard.Cell("10:2/2/1", "10:2", 2, 1, ""),
                        new SnapshotBoard.Note(
                                "10:3", "sticky", "10:1", "Kiosk staff refill cups\nwithout a queue", null, List.of()),
                        new SnapshotBoard.Note("10:4", "shape", "10:1", "Deposit machine", null, List.of()),
                        new SnapshotBoard.Connector(
                                "10:5",
                                "10:1",
                                "returns cup to",
                                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "10:3"),
                                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "10:4")),
                        new SnapshotBoard.Connector(
                                "10:6",
                                "10:1",
                                "",
                                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "10:4"),
                                new SnapshotBoard.End(SnapshotBoard.EndKind.FREE, null)))
                .endsWith(new SnapshotBoard.Note("10:9", "text", "10:1", "", null, List.of()));
        assertThat(board.limitations())
                .containsExactly(
                        new SnapshotIndex.Limitation("HIDDEN", 1), new SnapshotIndex.Limitation("NOT_CAPTURED", 1));

        var older = indexer.board(changed(fixture(), ",\n      \"freeEnds\": [\"to\"]", "")
                        .getBytes(StandardCharsets.UTF_8))
                .orElseThrow();
        assertThat(older.elements())
                .filteredOn(node -> node.id().equals("10:6"))
                .singleElement()
                .isEqualTo(new SnapshotBoard.Connector(
                        "10:6",
                        "10:1",
                        "",
                        new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "10:4"),
                        new SnapshotBoard.End(SnapshotBoard.EndKind.OUTSIDE, null)));
    }

    /** A note over a table in no one cell names the table, and so does its board record. */
    @Test
    void shouldNameTheTablesUnderANoteInNoOneCellOnTheBoard() throws IOException {
        var board = indexer.board(notPlaced("[\"10:2\"]", 1).getBytes(StandardCharsets.UTF_8))
                .orElseThrow();

        assertThat(board.elements())
                .contains(new SnapshotBoard.Note("10:4", "shape", "10:1", "Deposit machine", null, List.of("10:2")));
    }

    @Test
    void shouldKeepStampOmissionsWithoutAssigningThemToASection() {
        String document = "{\"normalizer\":\"figma-selection/1\",\"elements\":"
                + "[{\"id\":\"4:1\",\"kind\":\"text\",\"parent\":null,\"text\":\"Use\"}],\"limitations\":["
                + "{\"code\":\"IMAGE\",\"count\":4},{\"code\":\"MEDIA\",\"count\":1},"
                + "{\"code\":\"EMBED\",\"count\":1},{\"code\":\"WIDGET\",\"count\":2},"
                + "{\"code\":\"DRAWING\",\"count\":3},{\"code\":\"STAMP\",\"count\":5},"
                + "{\"code\":\"NOT_CAPTURED\",\"count\":4}]}";

        assertThat(indexer.index(document.getBytes(StandardCharsets.UTF_8)).limitations())
                .containsExactly(
                        new SnapshotIndex.Limitation("IMAGE", 4),
                        new SnapshotIndex.Limitation("MEDIA", 1),
                        new SnapshotIndex.Limitation("EMBED", 1),
                        new SnapshotIndex.Limitation("WIDGET", 2),
                        new SnapshotIndex.Limitation("DRAWING", 3),
                        new SnapshotIndex.Limitation("STAMP", 5),
                        new SnapshotIndex.Limitation("NOT_CAPTURED", 4));
    }

    private static byte[] withNodeTypes(int count, String breakdown) {
        return """
            {"normalizer":"figma-selection/1","elements":[{"id":"4:1","kind":"text","parent":null,"text":"Use"}],
             "limitations":[{"code":"NOT_CAPTURED","count":%d,"nodeTypes":%s}]}
            """.formatted(count, breakdown).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void shouldKeepAnUnknownKindBlockingRegardlessOfItsBreakdown() {
        var selection = indexer.selection(withNodeTypes(3, "{\"FUTURE_NOTE\":1,\"STAMP\":2}"));
        assertThat(selection.nodeTypes()).isEqualTo(Map.of("NOT_CAPTURED", Map.of("FUTURE_NOTE", 1, "STAMP", 2)));
        assertThat(selection.board().limitations()).containsExactly(new SnapshotIndex.Limitation("NOT_CAPTURED", 3));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "null",
                "[]",
                "{}",
                "{\"A\":2}",
                "{\"A\":0,\"B\":1}",
                "{\"A\":-1,\"B\":2}",
                "{\"A\":\"1\"}",
                "{\"A\":1,\"A\":1}",
                "{\"a note\":1}",
                "{\"1:2\":1}",
                "{\"A\":2147483647,\"B\":2147483647,\"C\":3}"
            })
    void shouldRejectInvalidNodeTypesOrTotals(String breakdown) {
        assertThatThrownBy(() -> indexer.index(withNodeTypes(1, breakdown)))
                .isInstanceOfSatisfying(
                        SnapshotRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(SnapshotRefusal.MALFORMED));
    }

    /** The fixture with one exact change. A change that matches nothing fails, so no case passes by accident. */
    private static String changed(String document, String target, String replacement) {
        assertThat(document).contains(target);
        return document.replace(target, replacement);
    }

    /** The fixture with the shape over the table in no one cell, and the limitation that counts it. */
    private static String notPlaced(String tables, int count) throws IOException {
        return changed(
                changed(
                        fixture(),
                        "\"text\": \"Deposit machine\"",
                        "\"text\": \"Deposit machine\", \"tables\": " + tables),
                "\"limitations\": [",
                "\"limitations\": [{\"code\": \"NOT_PLACED\", \"count\": " + count
                        + ", \"nodeTypes\": {\"SHAPE_WITH_TEXT\": " + count + "}},");
    }

    /**
     * A note over a table in no one cell keeps its own lines, and the index keeps the limitation that counts it: no cell
     * of that table can be read as holding no note.
     */
    @Test
    void shouldKeepTheNotPlacedLimitationWhenANoteLiesOverATableInNoOneCell() throws IOException {
        var index = indexer.index(notPlaced("[\"10:2\"]", 1).getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:4") || e.id().equals("10:2/2/1"))
                .containsExactly(
                        element("10:2/2/1", "figma.cell", "Wider impact × Use", "10:2", "Wider impact × Use: (empty)"),
                        element("10:4", "figma.shape", "Shape", "10:1", "Shape: Deposit machine"));
        assertThat(index.limitations())
                .containsExactly(
                        new SnapshotIndex.Limitation("NOT_PLACED", 1),
                        new SnapshotIndex.Limitation("HIDDEN", 1),
                        new SnapshotIndex.Limitation("NOT_CAPTURED", 1));
    }

    /** A note over a table names the cell under it, and an empty cell says how many notes sit on it. */
    @Test
    void shouldNameTheCellThatANoteSitsInAndCountItsNotesWhenTheCellHasNoTextOfItsOwn() throws IOException {
        var placed = changed(
                fixture(), "\"text\": \"Deposit machine\"", "\"text\": \"Deposit machine\", \"cell\": \"10:2/2/1\"");

        var index = indexer.index(placed.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:4") || e.id().equals("10:2/2/1"))
                .containsExactly(
                        element(
                                "10:2/2/1",
                                "figma.cell",
                                "Wider impact × Use",
                                "10:2",
                                "Wider impact × Use: (no text of its own; 1 note on it)"),
                        element(
                                "10:4",
                                "figma.shape",
                                "Shape in Wider impact × Use",
                                "10:1",
                                "Shape in Wider impact × Use: Deposit machine"));
    }

    @Test
    void shouldNameACellByItsPositionWhenItsHeaderCellIsNotInTheDocument() throws IOException {
        var withoutHeader = changed(
                fixture(),
                "    {\n      \"id\": \"10:2/1/0\",\n      \"kind\": \"cell\",\n      \"parent\": \"10:2\",\n"
                        + "      \"row\": 1,\n      \"column\": 0,\n      \"text\": \"Gains\"\n    },\n",
                "");

        var index = indexer.index(withoutHeader.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:2/1/1"))
                .extracting(SnapshotIndex.Element::label)
                .containsExactly("Row 2 × Use");
    }

    @Test
    void shouldNameACellByItsPositionWhenItsHeaderStartsWithABlankLine() throws IOException {
        var blankFirstLine = changed(fixture(), "\"text\": \"Gains\"", "\"text\": \"  \\nGains\"");

        var index = indexer.index(blankFirstLine.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:2/1/1"))
                .extracting(SnapshotIndex.Element::label)
                .containsExactly("Row 2 × Use");
    }

    @Test
    void shouldSplitEveryLineBreakIntoItsOwnCitableLineWhenANameOrLabelHoldsOne() throws IOException {
        var document = changed(
                changed(fixture(), "\"name\": \"Refill journey\"", "\"name\": \"Refill\\njourney\""),
                "\"text\": \"returns cup to\"",
                "\"text\": \"returns\\rcup to\"");

        var index = indexer.index(document.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:1") || e.id().equals("10:5"))
                .extracting(SnapshotIndex.Element::label, SnapshotIndex.Element::text)
                .containsExactly(
                        tuple("Section Refill", List.of("Section: Refill", "Section: journey")),
                        tuple(
                                "Connector “returns cup to”",
                                List.of("Connector “returns cup to” from “Kiosk staff refill cups” to “Deposit"
                                        + " machine”")));
    }

    @Test
    void shouldSplitUnicodeLineBreaksInNamesAndEvidence() throws IOException {
        var document = changed(fixture(), "Refill journey", "Refill\\u2028journey\\u2029map\\u0085draft");

        assertThat(indexer.index(document.getBytes(StandardCharsets.UTF_8))
                        .elements()
                        .getFirst())
                .isEqualTo(new SnapshotIndex.Element(
                        "10:1",
                        "figma.section",
                        "Section Refill",
                        null,
                        List.of("Section: Refill", "Section: journey", "Section: map", "Section: draft")));
    }

    @Test
    void shouldKeepEveryPreviewedLineOfAConnectorLabel() throws IOException {
        var document = changed(fixture(), "returns cup to", "returns cup to\\nrefund on arrival");

        assertThat(indexer.index(document.getBytes(StandardCharsets.UTF_8)).elements())
                .filteredOn(e -> e.id().equals("10:5"))
                .flatExtracting(SnapshotIndex.Element::text)
                .anySatisfy(line -> assertThat(line).contains("refund on arrival"));
    }

    @Test
    void shouldUseThePreviewPositionForAHeaderWithOnlyNonBreakingSpace() throws IOException {
        var document = changed(fixture(), "\"text\": \"Gains\"", "\"text\": \"\\u00a0\"");

        assertThat(indexer.index(document.getBytes(StandardCharsets.UTF_8)).elements())
                .filteredOn(e -> e.id().equals("10:2/1/1"))
                .extracting(SnapshotIndex.Element::label)
                .containsExactly("Row 2 × Use");
    }

    /** Review probe: the plugin writes a connector label's line break as {@code \n} and previews the whole label. */
    @Test
    void shouldKeepEveryLineOfAConnectorLabelCitableWhenTheLabelHoldsALineBreak() throws IOException {
        var document =
                changed(fixture(), "\"text\": \"returns cup to\"", "\"text\": \"returns cup to\\nfor a refund\"");

        var index = indexer.index(document.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:5"))
                .flatExtracting(SnapshotIndex.Element::text)
                .anySatisfy(line -> assertThat(line).contains("for a refund"));
    }

    @Test
    void shouldCutALongEndNameByCharactersAndGroupALargeCount() throws IOException {
        String emoji = "\uD83D\uDE80";
        var document = changed(
                changed(fixture(), "Deposit machine", "x".repeat(38) + emoji + "tail"),
                "\"rows\": 3",
                "\"rows\": 1000");
        var cells = new StringBuilder();
        for (int row = 3; row < 1000; row++) {
            for (int column = 0; column < 3; column++) {
                cells.append(",{\"id\":\"10:2/")
                        .append(row)
                        .append('/')
                        .append(column)
                        .append("\",\"kind\":\"cell\",\"parent\":\"10:2\",\"row\":")
                        .append(row)
                        .append(",\"column\":")
                        .append(column)
                        .append(",\"text\":\"\"}");
            }
        }
        var large = changed(
                document,
                "\"text\": \"Less waste at events\"\n    }",
                "\"text\": \"Less waste at events\"\n    }" + cells);

        var index = indexer.index(large.getBytes(StandardCharsets.UTF_8));

        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:2") || e.id().equals("10:6"))
                .extracting(SnapshotIndex.Element::label)
                .containsExactly("Table, 1,000 rows × 3 columns", "Connector");
        assertThat(index.elements())
                .filteredOn(e -> e.id().equals("10:6"))
                .flatExtracting(SnapshotIndex.Element::text)
                .containsExactly("Connector from “" + "x".repeat(38) + emoji + "…” to nothing in the selection");
    }

    /** Review probe: an author who only pressed Enter in a note, cell or section name gets it captured as {@code \n}. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Deposit machine", "Fewer cups in park bins", "Gains", "Refill journey"})
    void shouldReadTextThatHoldsOnlyLineBreaks(String authored) throws IOException {
        var document = changed(fixture(), "\"" + authored + "\"", "\"\\n\"");

        var index = indexer.index(document.getBytes(StandardCharsets.UTF_8));

        // 16 since the fixture holds an empty text too.
        assertThat(index.elements()).hasSize(16);
    }

    /** Review probe: a header with a long run of inner spaces is trimmed in linear time, as {@code trim()} does. */
    @Test
    void shouldTrimALongHeaderInLinearTime() throws IOException {
        var document = changed(fixture(), "\"text\": \"Gains\"", "\"text\": \"x" + " ".repeat(40_000) + "y\"");

        assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> indexer.index(document.getBytes(StandardCharsets.UTF_8)));
    }

    /** Review probe: a long text is read once, not once for every connector that ends at it. */
    @Test
    void shouldReadAManyLineNoteInLinearTimeWhenManyConnectorsEndAtIt() {
        var elements = new StringBuilder("{\"id\":\"1:1\",\"kind\":\"sticky\",\"parent\":null,\"text\":\"a")
                .append("\\n".repeat(500_000))
                .append("\"}");
        for (int i = 1; i < FigmaSelectionIndexer.MAX_ELEMENTS; i++)
            elements.append(",{\"id\":\"2:")
                    .append(i)
                    .append("\",\"kind\":\"connector\",\"parent\":null,")
                    .append("\"text\":\"\",\"from\":\"1:1\",\"to\":\"1:1\"}");
        var document = boardOf(elements);

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> indexer.index(document));
    }

    /** Review probe: a header is read once, not once for every cell that it names. */
    @Test
    void shouldReadAManyLineHeaderInLinearTimeWhenItNamesManyCells() {
        int rows = FigmaSelectionIndexer.MAX_ELEMENTS - 1;
        var elements = new StringBuilder("{\"id\":\"3:1\",\"kind\":\"table\",\"parent\":null,\"rows\":")
                .append(rows)
                .append(",\"columns\":1,\"headerRow\":true,\"headerColumn\":false}");
        for (int row = 0; row < rows; row++)
            elements.append(",{\"id\":\"3:1/")
                    .append(row)
                    .append("/0\",\"kind\":\"cell\",\"parent\":\"3:1\",\"row\":")
                    .append(row)
                    .append(",\"column\":0,\"text\":\"")
                    .append(row == 0 ? "a" + "\\n".repeat(500_000) : "")
                    .append("\"}");
        var document = boardOf(elements);

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> indexer.index(document));
    }

    /** A header repeats in every line of every cell below it, so a small document could ask for gigabytes of text. */
    @Test
    void shouldRefuseADocumentWhoseHeaderTextWouldMultiplyPastItsLimit() {
        var table = """
            {"id":"3:1","kind":"table","parent":null,"rows":2,"columns":1,"headerRow":true,"headerColumn":false},
            """;
        var header = """
            {"id":"3:1/0/0","kind":"cell","parent":"3:1","row":0,"column":0,"text":"%s"},
            """.formatted("h".repeat(500_000));
        var cell = """
            {"id":"3:1/1/0","kind":"cell","parent":"3:1","row":1,"column":0,"text":"a%s"}
            """.formatted("\\n".repeat(500_000));
        var document = boardOf(table + header + cell);

        assertTimeoutPreemptively(
                Duration.ofSeconds(10),
                () -> assertThatThrownBy(() -> indexer.index(document))
                        .isInstanceOfSatisfying(
                                SnapshotRefusedException.class,
                                refused -> assertThat(refused.refusal()).isEqualTo(SnapshotRefusal.TOO_LARGE)));
    }

    /**
     * 4,000 references to one first line cost about the same whether it holds 4,000 or 400,000 characters: the text is
     * read once, not once for each reference. Reading it for each reference would make the long case take seconds, a
     * hundred times the short one.
     */
    @Test
    void shouldReadALongTextOnceHoweverManyReferencesNameIt() {
        indexer.index(connectorsTo(100, 4_000));
        long shortText = fastestOfThree(() -> indexer.index(connectorsTo(4_000, 4_000)));
        long longText = fastestOfThree(() -> indexer.index(connectorsTo(4_000, 400_000)));

        assertThat(longText).isLessThan(10 * shortText + Duration.ofMillis(300).toNanos());
    }

    private static byte[] connectorsTo(int references, int length) {
        var elements = new StringBuilder("{\"id\":\"1:1\",\"kind\":\"sticky\",\"parent\":null,\"text\":\"")
                .append("x".repeat(length))
                .append("\"}");
        for (int i = 0; i < references; i++)
            elements.append(",{\"id\":\"2:")
                    .append(i)
                    .append("\",\"kind\":\"connector\",\"parent\":null,")
                    .append("\"text\":\"\",\"from\":\"1:1\",\"to\":\"1:1\"}");
        return boardOf(elements);
    }

    private static long fastestOfThree(Runnable run) {
        long fastest = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            long start = System.nanoTime();
            run.run();
            fastest = Math.min(fastest, System.nanoTime() - start);
        }
        return fastest;
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"color\":\"red\"",
                "\"color\":\"#12345678\"",
                "\"displayedAuthor\":\"\"",
                "\"displayedAuthor\":\"user\\nname\"",
                "\"bounds\":{\"x\":0,\"y\":0,\"width\":1}",
                "\"bounds\":{\"x\":0,\"y\":0,\"width\":1,\"height\":-2}",
                "\"bounds\":{\"x\":1e10,\"y\":0,\"width\":1,\"height\":2}",
                "\"bounds\":{\"x\":0,\"y\":0,\"width\":1,\"height\":2,\"url\":\"hidden\"}"
            })
    void shouldRefuseMalformedDisplayFields(String field) {
        var document = boardOf("""
                {"id":"1:2","kind":"sticky","parent":null,"text":"Label",%s}
                """.formatted(field));
        assertThatThrownBy(() -> indexer.index(document))
                .isInstanceOfSatisfying(
                        SnapshotRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(SnapshotRefusal.MALFORMED));
    }

    private static byte[] boardOf(CharSequence elements) {
        var document = ("{\"normalizer\":\"figma-selection/1\",\"elements\":[" + elements + "],\"limitations\":[]}")
                .getBytes(StandardCharsets.UTF_8);
        assertThat(document.length).isLessThanOrEqualTo(FigmaSelectionIndexer.MAX_BYTES);
        return document;
    }

    /**
     * Any text a member can write, in a note, a section name, a header and a connector label: the index is valid and
     * holds no line break or lone surrogate, or the whole document is refused with a code. Never another exception.
     */
    @Test
    void shouldIndexOrRefuseEveryGeneratedTextWithinATimeBound() throws IOException {
        String valid = fixture();
        String[] pieces = {
            "a",
            " ",
            "\u00A0",
            "\n",
            "\r",
            "\r\n",
            "\u000B",
            "\f",
            "\u0085",
            "\u2028",
            "\u2029",
            "\uD800",
            "\uDC00",
            "\uD83D\uDE80",
            "\uFEFF",
            "\t"
        };
        var random = new Random(5577);
        var texts =
                new ArrayList<String>(List.of("", " ".repeat(100_000), "\n".repeat(100_000), "\uD800".repeat(100_000)));
        for (int n = 0; n < 200; n++) {
            var text = new StringBuilder();
            int length = n < 190 ? random.nextInt(12) : 100_000;
            for (int i = 0; i < length; i++) text.append(pieces[random.nextInt(pieces.length)]);
            texts.add(text.toString());
        }

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (String text : texts) {
                String json = escaped(text);
                String document = valid.replace("\"Kiosk staff refill cups\\nwithout a queue\"", json)
                        .replace("\"Refill journey\"", json)
                        .replace("\"Gains\"", json)
                        .replace("\"returns cup to\"", json);
                try {
                    for (var element : indexer.index(document.getBytes(StandardCharsets.UTF_8))
                            .elements()) {
                        for (String line : element.text())
                            assertThat(line).satisfies(FigmaSelectionIndexerTest::isOneWellFormedLine);
                        assertThat(element.label()).satisfies(FigmaSelectionIndexerTest::isOneWellFormedLine);
                    }
                } catch (SnapshotRefusedException refused) {
                    assertThat(refused).hasMessage(refused.refusal().name());
                }
            }
        });
    }

    private static void isOneWellFormedLine(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            assertThat("\n\r\u000B\f\u0085\u2028\u2029".indexOf(c))
                    .as("a line break in %s", line)
                    .isNegative();
            if (Character.isHighSurrogate(c)) {
                assertThat(i + 1 < line.length() && Character.isLowSurrogate(line.charAt(i + 1)))
                        .isTrue();
                i++;
            } else {
                assertThat(Character.isLowSurrogate(c)).as("a lone surrogate").isFalse();
            }
        }
    }

    /** A JSON string with every character outside printable ASCII escaped, so a lone surrogate reaches the parser. */
    private static String escaped(String text) {
        var json = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x20 && c < 0x7F && c != '"' && c != '\\') json.append(c);
            else json.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
        }
        return json.append('"').toString();
    }

    static Stream<Arguments> refusedDocuments() throws IOException {
        String valid = fixture();
        return Stream.of(
                Arguments.of(
                        "another normalizer",
                        changed(valid, "figma-selection/1", "figma-selection/2"),
                        SnapshotRefusal.UNSUPPORTED_VERSION),
                Arguments.of("not JSON", "{\"normalizer\":", SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a duplicate key",
                        changed(valid, "\"name\": \"Refill journey\"", "\"name\": \"A\", \"name\": \"B\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "an unpublished root key",
                        changed(valid, "\"elements\":", "\"author\": \"Ada\", \"elements\":"),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "an author on a note",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"authorName\": \"Ada\""),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "a cell on a connector",
                        changed(
                                valid,
                                "\"text\": \"returns cup to\"",
                                "\"text\": \"returns cup to\", \"cell\": \"10:2/2/1\""),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "a note placed in a table rather than a cell",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"cell\": \"10:2\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note placed in a cell that the document does not hold",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"cell\": \"10:2/9/9\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note placed in no cell",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"cell\": null"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note over a table without the limitation that counts it",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"tables\": [\"10:2\"]"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a count of notes over a table that names none",
                        notPlaced("[\"10:2\"]", 2),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note over a table that also names a cell",
                        changed(
                                notPlaced("[\"10:2\"]", 1),
                                "\"tables\": [\"10:2\"]",
                                "\"tables\": [\"10:2\"], \"cell\": \"10:2/2/1\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of("a note over no table", notPlaced("[]", 1), SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note over a cell rather than a table",
                        notPlaced("[\"10:2/2/1\"]", 1),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note over one table twice", notPlaced("[\"10:2\", \"10:2\"]", 1), SnapshotRefusal.MALFORMED),
                Arguments.of("a note over a table named by a number", notPlaced("[10]", 1), SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "tables on a connector",
                        changed(
                                valid,
                                "\"text\": \"returns cup to\"",
                                "\"text\": \"returns cup to\", \"tables\": [\"10:2\"]"),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "a missing key",
                        changed(valid, "\"headerRow\": true,\n      \"headerColumn\": true", "\"headerRow\": true"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a kind it does not read",
                        changed(valid, "\"kind\": \"shape\"", "\"kind\": \"image\""),
                        SnapshotRefusal.UNSUPPORTED_CONTENT),
                Arguments.of(
                        "a cell id that is not its position",
                        changed(valid, "\"id\": \"10:2/1/1\"", "\"id\": \"10:2/9/9\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a connector end the document does not hold",
                        changed(valid, "\"from\": \"10:3\"", "\"from\": \"99:1\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a parent the document does not hold",
                        changed(
                                valid,
                                "\"parent\": \"10:1\",\n      \"text\": \"Deposit machine\"",
                                "\"parent\": \"99:1\",\n      \"text\": \"Deposit machine\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a limitation code it does not publish",
                        changed(valid, "\"code\": \"HIDDEN\"", "\"code\": \"COLOUR\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a negative row count",
                        changed(valid, "\"rows\": 3", "\"rows\": -3"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "two elements with one id",
                        changed(valid, "\"id\": \"10:6\"", "\"id\": \"10:5\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "an id that holds a name",
                        changed(valid, "\"id\": \"10:6\"", "\"id\": \"ada-lovelace\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "an id that holds a file path",
                        changed(valid, "\"id\": \"10:6\"", "\"id\": \"/home/ada/board\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "more than 2 MiB",
                        changed(valid, "Deposit machine", "x".repeat(FigmaSelectionIndexer.MAX_BYTES)),
                        SnapshotRefusal.TOO_LARGE),
                Arguments.of("more than 5,000 elements", tooManyElements(), SnapshotRefusal.TOO_LARGE),
                Arguments.of(
                        "an element that is its own parent",
                        changed(
                                valid,
                                "\"id\": \"10:1\",\n      \"kind\": \"section\",\n      \"parent\": null",
                                "\"id\": \"10:1\",\n      \"kind\": \"section\",\n      \"parent\": \"10:1\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a note below a connector",
                        changed(
                                valid,
                                "\"parent\": \"10:1\",\n      \"text\": \"Deposit machine\"",
                                "\"parent\": \"10:5\",\n      \"text\": \"Deposit machine\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a connector with an empty list of free ends",
                        changed(valid, "\"freeEnds\": [\"to\"]", "\"freeEnds\": []"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a free end that a connector does not have",
                        changed(valid, "\"freeEnds\": [\"to\"]", "\"freeEnds\": [\"middle\"]"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a free end that names an element",
                        changed(valid, "\"freeEnds\": [\"to\"]", "\"freeEnds\": [\"from\"]"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "a free end listed twice",
                        changed(valid, "\"freeEnds\": [\"to\"]", "\"freeEnds\": [\"to\", \"to\"]"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "free ends that are not a list",
                        changed(valid, "\"freeEnds\": [\"to\"]", "\"freeEnds\": \"to\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "free ends on a note",
                        changed(
                                valid,
                                "\"text\": \"Deposit machine\"",
                                "\"text\": \"Deposit machine\", \"freeEnds\": [\"to\"]"),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "a note below a table",
                        changed(
                                valid,
                                "\"parent\": \"10:1\",\n      \"text\": \"Deposit machine\"",
                                "\"parent\": \"10:2\",\n      \"text\": \"Deposit machine\""),
                        SnapshotRefusal.MALFORMED));
    }

    private static String tooManyElements() {
        var elements = new StringBuilder();
        for (int i = 0; i <= FigmaSelectionIndexer.MAX_ELEMENTS; i++) {
            if (i > 0) elements.append(',');
            elements.append("{\"id\":\"4:").append(i).append("\",\"kind\":\"text\",\"parent\":null,\"text\":\"x\"}");
        }
        return "{\"normalizer\":\"figma-selection/1\",\"elements\":[" + elements + "],\"limitations\":[]}";
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedDocuments")
    void shouldRefuseTheWholeDocumentWithACodeAloneWhenItIsNotExactlyThePublishedShape(
            String name, String document, SnapshotRefusal expected) {
        assertThatThrownBy(() -> indexer.index(document.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(
                        SnapshotRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(expected))
                .hasMessage(expected.name());
    }
}
