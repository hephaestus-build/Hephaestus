package de.tum.cit.aet.hephaestus.work.integrations.figma.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.FigJamSectionDTO;
import de.tum.cit.aet.hephaestus.work.spi.FigJamSectionDTO.Bounds;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusedException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the {@code figma-selection/1} document that the Figma plugin captures in FigJam. The member previewed exactly
 * this document, so the plugin's preview ({@code figma-plugin/src/preview.ts}) words each element as this class does.
 * Both read the fixture {@code board-review/figma-v1.json}.
 *
 * <p>Every key is checked: a document with a key this version does not publish is refused, never read in part.
 */
@Component
@ConditionalOnServerRole
public class FigmaSelectionIndexer implements SnapshotIndexer {
    public static final String NORMALIZER = "figma-selection/1";

    /** The January limits on one snapshot (CONTRACT § 3). */
    static final int MAX_BYTES = 2 * 1024 * 1024;

    static final int MAX_ELEMENTS = 5000;

    /** The characters that table headers may add to the cells below them, each time a cell repeats them. */
    static final long MAX_HEADER_CHARACTERS = 8 * 1024 * 1024;

    /** A node id, or a table's id with a cell's row and column. Nothing else, so an id never holds a name or a path. */
    private static final Pattern ELEMENT_ID = Pattern.compile("[0-9I:;/-]+");

    private static final Pattern NODE_TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    private static final ItemKind BOARD = new ItemKind(ItemKind.CAPTURED_BOARD);
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();
    private static final Set<String> ROOT_KEYS = Set.of("normalizer", "elements", "limitations");
    private static final Set<String> TEXT_KEYS = Set.of("id", "kind", "parent", "text");
    private static final Map<String, Set<String>> ELEMENT_KEYS = Map.of(
            "section", Set.of("id", "kind", "parent", "name"),
            "table", Set.of("id", "kind", "parent", "rows", "columns", "headerRow", "headerColumn"),
            "cell", Set.of("id", "kind", "parent", "row", "column", "text"),
            "sticky", TEXT_KEYS,
            "shape", TEXT_KEYS,
            "text", TEXT_KEYS,
            "connector", Set.of("id", "kind", "parent", "text", "from", "to"));
    /**
     * A note names the table cell under its centre, when the plugin found exactly one. A note that lies over a table
     * and names no cell names the tables under it instead, and the {@code NOT_PLACED} limitation counts it.
     */
    private static final Set<String> PLACED = Set.of("cell", "tables", "bounds");

    private static final Map<String, Set<String>> OPTIONAL_KEYS = Map.of(
            "sticky",
            Set.of("cell", "tables", "displayedAuthor", "color", "bounds"),
            "section",
            Set.of("bounds"),
            "shape",
            PLACED,
            "text",
            PLACED,
            "connector",
            Set.of("freeEnds"));
    /** The omission count describes the selection. It cannot identify a section or a voter. */
    private static final String STAMP = "STAMP";

    private static final String NOT_PLACED = "NOT_PLACED";

    /**
     * What the plugin left out, by reason or by the kind of node. {@code NOT_PLACED} counts the notes over a table in
     * no one cell: the document does not say which cell holds them, so a cell without a note can still have one.
     */
    private static final Set<String> LIMITATION_CODES = Set.of(
            "HIDDEN", "EXCLUDED", "NOT_CAPTURED", "IMAGE", "MEDIA", "EMBED", "WIDGET", "DRAWING", STAMP, NOT_PLACED);

    private static final int END_NAME_LENGTH = 40;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(BOARD);
    }

    @Override
    public String normalizer() {
        return NORMALIZER;
    }

    @Override
    public SnapshotIndex index(byte[] normalized) {
        return checked(normalized).index();
    }

    private record Checked(JsonNode root, SnapshotIndex index) {}

    private static Checked checked(byte[] normalized) {
        if (normalized.length > MAX_BYTES) throw refused(SnapshotRefusal.TOO_LARGE);
        JsonNode root = readTree(normalized);
        if (!root.isObject()) throw refused(SnapshotRefusal.MALFORMED);
        JsonNode normalizer = root.path("normalizer");
        if (!normalizer.isString() || !NORMALIZER.equals(normalizer.stringValue()))
            throw refused(SnapshotRefusal.UNSUPPORTED_VERSION);
        requireKeys(root, ROOT_KEYS, Set.of());
        JsonNode elements = root.path("elements");
        if (!elements.isArray()) throw refused(SnapshotRefusal.MALFORMED);
        if (elements.size() > MAX_ELEMENTS) throw refused(SnapshotRefusal.TOO_LARGE);

        var byId = new HashMap<String, JsonNode>();
        for (JsonNode element : elements) {
            if (!element.isObject()) throw refused(SnapshotRefusal.MALFORMED);
            String kind = string(element, "kind");
            @Nullable Set<String> keys = ELEMENT_KEYS.get(kind);
            if (keys == null) throw refused(SnapshotRefusal.UNSUPPORTED_CONTENT);
            requireKeys(element, keys, OPTIONAL_KEYS.getOrDefault(kind, Set.of()));
            FigJamLayout.check(element);
            String id = string(element, "id");
            if (!ELEMENT_ID.matcher(id).matches()
                    || id.length() > SnapshotIndex.Element.MAX_ID_LENGTH
                    || byId.putIfAbsent(id, element) != null) throw refused(SnapshotRefusal.MALFORMED);
        }
        var names = Names.of(elements, byId);
        var budget = new HeaderBudget();
        var indexed = new ArrayList<SnapshotIndex.Element>();
        var seen = new HashSet<String>();
        int notPlaced = 0;
        for (JsonNode element : elements) {
            requireParentBefore(element, seen, byId);
            indexed.add(element(element, byId, names, budget));
            seen.add(string(element, "id"));
            if (overTables(element, byId)) notPlaced++;
        }
        // Every parent and connector end was checked against the document, and every line was split above.
        return new Checked(root, new SnapshotIndex(indexed, limitations(root.path("limitations"), notPlaced)));
    }

    /** The same document as {@link #index} reads it, as typed records: {@link #index} refuses what this refuses. */
    @Override
    public Optional<SnapshotBoard> board(byte[] normalized) {
        return Optional.of(selection(normalized).board());
    }

    public List<FigJamSectionDTO> sections(byte[] normalized) {
        return FigJamLayout.sections(checked(normalized).root().path("elements"));
    }

    /** How much a board holds. */
    public record Size(int sections, int stickies) {}

    public Size size(byte[] normalized) {
        int sections = 0;
        int stickies = 0;
        for (var element : checked(normalized).root().path("elements")) {
            var kind = string(element, "kind");
            if ("section".equals(kind)) sections++;
            if ("sticky".equals(kind)) stickies++;
        }
        return new Size(sections, stickies);
    }

    /** What only the sender sees of an element. The plugin sends no box for a table, a cell or a connector. */
    public record Look(
            @Nullable Bounds bounds,
            @Nullable String color,
            @Nullable String author) {}

    /** The whole board, with a look for each element by its id. */
    public record Layout(SnapshotBoard board, Map<String, Look> looks) {}

    public Layout layout(byte[] normalized) {
        var checked = checked(normalized);
        var elements = checked.root().path("elements");
        return new Layout(FigmaBoard.of(elements, checked.index().limitations()), FigJamLayout.looks(elements));
    }

    /** Absent breakdowns stay absent. An omission code is not a count of all nodes of that type. */
    public record Selection(SnapshotBoard board, Map<String, Map<String, Integer>> nodeTypes) {}

    public Selection selection(byte[] normalized) {
        var checked = checked(normalized);
        var breakdowns = new HashMap<String, Map<String, Integer>>();
        for (var limitation : checked.root().path("limitations")) {
            if (!limitation.has("nodeTypes")) continue;
            var types = limitation.path("nodeTypes");
            var counts = new HashMap<String, Integer>();
            for (var type : types.propertyNames())
                counts.put(type, types.path(type).intValue());
            breakdowns.put(string(limitation, "code"), Map.copyOf(counts));
        }
        var board =
                FigmaBoard.of(checked.root().path("elements"), checked.index().limitations());
        return new Selection(board, Map.copyOf(breakdowns));
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser's message quotes the submitted document.
    private static JsonNode readTree(byte[] normalized) {
        try {
            return JSON.readTree(normalized);
        } catch (JacksonException e) {
            throw refused(SnapshotRefusal.MALFORMED);
        }
    }

    /**
     * A parent comes before its children and is a section, or the table of a cell, as the plugin writes them. So no
     * element is its own ancestor, and nothing hangs below a note or a connector.
     */
    private static void requireParentBefore(JsonNode element, Set<String> seen, Map<String, JsonNode> byId) {
        boolean cell = "cell".equals(string(element, "kind"));
        if (element.path("parent").isNull()) {
            if (cell) throw refused(SnapshotRefusal.MALFORMED);
            return;
        }
        String parentId = string(element, "parent");
        @Nullable JsonNode parent = byId.get(parentId);
        if (parent == null || !seen.contains(parentId) || !(cell ? "table" : "section").equals(string(parent, "kind")))
            throw refused(SnapshotRefusal.MALFORMED);
    }

    /**
     * Each element's name as another element refers to it: a connector end's name, and a cell's trimmed text as a
     * header. Read once for each element, before any element is built, so a long text costs its length once however
     * many connectors end at it or cells it heads.
     */
    private record Names(Map<String, String> ends, Map<String, String> headers, Map<String, Integer> placed) {
        static Names of(JsonNode elements, Map<String, JsonNode> byId) {
            var ends = new HashMap<String, String>();
            var headers = new HashMap<String, String>();
            var placed = new HashMap<String, Integer>();
            for (JsonNode element : elements) {
                String id = string(element, "id");
                String kind = string(element, "kind");
                @Nullable String cell = placedIn(element, byId);
                if (cell != null) placed.merge(cell, 1, Integer::sum);
                String words = switch (kind) {
                    case "section" -> string(element, "name");
                    case "table" -> "";
                    default -> string(element, "text");
                };
                String first = FigmaText.firstLine(words);
                ends.put(id, first.isEmpty() ? "a " + kind : "“" + FigmaText.cut(first, END_NAME_LENGTH) + "”");
                // The first line, trimmed: a header whose first line is blank names nothing, so the position names
                // the cell.
                String header = FigmaText.jsTrim(first);
                if ("cell".equals(kind) && !header.isEmpty()) headers.put(id, header);
            }
            return new Names(ends, headers, placed);
        }

        /** A connector end, by its element's first line. An end without an element holds no content. */
        String end(@Nullable String id) {
            // Outside the selection, left out, or attached to no node: the document holds nothing there.
            return id == null ? "nothing in the selection" : ends.getOrDefault(id, "nothing in the selection");
        }
    }

    /**
     * A cell repeats its headers in its label and on each of its lines, so a long header over many lines would grow far
     * beyond the document. Each repeat is counted before it is built.
     */
    private static final class HeaderBudget {
        private long left = MAX_HEADER_CHARACTERS;

        void spend(long characters) {
            left -= characters;
            if (left < 0) throw refused(SnapshotRefusal.TOO_LARGE);
        }
    }

    private static SnapshotIndex.Element element(
            JsonNode element, Map<String, JsonNode> byId, Names names, HeaderBudget budget) {
        String id = string(element, "id");
        String kind = string(element, "kind");
        @Nullable String parent = nullableId(element, "parent", byId);
        return switch (kind) {
            case "section" -> {
                String name = string(element, "name");
                yield new SnapshotIndex.Element(
                        id,
                        "figma.section",
                        "Section " + FigmaText.shown(FigmaText.firstLine(name)),
                        parent,
                        FigmaText.prefixed("Section", name));
            }
            case "table" -> {
                int rows = count(element, "rows");
                int columns = count(element, "columns");
                bool(element, "headerRow");
                bool(element, "headerColumn");
                String size = FigmaText.plural(rows, "row") + " × " + FigmaText.plural(columns, "column");
                yield new SnapshotIndex.Element(id, "figma.table", "Table, " + size, parent, List.of("Table, " + size));
            }
            case "cell" -> cell(element, id, parent, byId, names, budget);
            case "connector" -> connector(element, id, parent, byId, names);
            default -> note(element, id, kind, parent, byId, names, budget);
        };
    }

    /** A placed note: its name and the label of the cell it sits in, each line counted against the header budget. */
    private static SnapshotIndex.Element note(
            JsonNode element,
            String id,
            String kind,
            @Nullable String parent,
            Map<String, JsonNode> byId,
            Names names,
            HeaderBudget budget) {
        String text = string(element, "text");
        String name = textName(kind);
        @Nullable String cellId = placedIn(element, byId);
        @Nullable JsonNode cell = cellId == null ? null : byId.get(cellId);
        if (cell != null) {
            String tableId = string(cell, "parent");
            @Nullable JsonNode table = byId.get(tableId);
            if (table == null || !"table".equals(string(table, "kind"))) throw refused(SnapshotRefusal.MALFORMED);
            name += " in "
                    + cellLabel(
                            table,
                            tableId,
                            count(cell, "row"),
                            count(cell, "column"),
                            names,
                            FigmaText.lines(text).size(),
                            budget);
        }
        return new SnapshotIndex.Element(id, "figma." + kind, name, parent, FigmaText.prefixed(name, text));
    }

    /** The cell a note names, which must be a cell of this document. */
    private static @Nullable String placedIn(JsonNode element, Map<String, JsonNode> byId) {
        if (!element.has("cell")) return null;
        String cell = string(element, "cell");
        @Nullable JsonNode placed = byId.get(cell);
        if (placed == null || !"cell".equals(string(placed, "kind"))) throw refused(SnapshotRefusal.MALFORMED);
        return cell;
    }

    /**
     * Whether a note lies over tables in no one cell. It names each table once, every one a table of this document,
     * and names no cell beside them.
     */
    private static boolean overTables(JsonNode element, Map<String, JsonNode> byId) {
        if (!element.has("tables")) return false;
        JsonNode tables = element.path("tables");
        if (element.has("cell") || !tables.isArray() || tables.isEmpty()) throw refused(SnapshotRefusal.MALFORMED);
        var named = new HashSet<String>();
        for (JsonNode table : tables) {
            if (!table.isString()) throw refused(SnapshotRefusal.MALFORMED);
            @Nullable JsonNode found = byId.get(table.stringValue());
            if (found == null || !"table".equals(string(found, "kind")) || !named.add(table.stringValue()))
                throw refused(SnapshotRefusal.MALFORMED);
        }
        return true;
    }

    private static String textName(String kind) {
        return switch (kind) {
            case "sticky" -> "Sticky note";
            case "shape" -> "Shape";
            case "text" -> "Text";
            default -> throw refused(SnapshotRefusal.UNSUPPORTED_CONTENT);
        };
    }

    /** A cell's id is its table's id, its row and its column, and its parent is that table. */
    private static SnapshotIndex.Element cell(
            JsonNode element,
            String id,
            @Nullable String parent,
            Map<String, JsonNode> byId,
            Names names,
            HeaderBudget budget) {
        int row = count(element, "row");
        int column = count(element, "column");
        if (parent == null) throw refused(SnapshotRefusal.MALFORMED);
        @Nullable JsonNode table = byId.get(parent);
        if (table == null
                || !"table".equals(string(table, "kind"))
                || row >= count(table, "rows")
                || column >= count(table, "columns")
                || !id.equals(parent + "/" + row + "/" + column)) throw refused(SnapshotRefusal.MALFORMED);
        String text = string(element, "text");
        String label = cellLabel(
                table, parent, row, column, names, FigmaText.lines(text).size(), budget);
        // An empty position whose capture is complete is one line that names it, so a gap can be cited. Notes on it are
        // their own elements, and the line says how many there are.
        int notes = names.placed().getOrDefault(id, 0);
        List<String> lines = text.isEmpty() && notes > 0
                ? List.of(label + ": (no text of its own; " + FigmaText.plural(notes, "note") + " on it)")
                : FigmaText.prefixed(label, text);
        return new SnapshotIndex.Element(id, "figma.cell", label, parent, lines);
    }

    /**
     * "row header × column header" where the member confirmed headers, the position otherwise. A header is read only
     * from this document, so a label never shows a cell that the member left out.
     */
    private static String cellLabel(
            JsonNode table, String tableId, int row, int column, Names names, int lines, HeaderBudget budget) {
        String position = "Row " + (row + 1) + ", column " + (column + 1);
        // A header cell is named by its position: the corner is not its header.
        if ((bool(table, "headerRow") && row == 0) || (bool(table, "headerColumn") && column == 0)) return position;
        @Nullable
        String rowHeader =
                bool(table, "headerColumn") && column > 0 ? names.headers().get(tableId + "/" + row + "/0") : null;
        @Nullable
        String columnHeader =
                bool(table, "headerRow") && row > 0 ? names.headers().get(tableId + "/0/" + column) : null;
        if (rowHeader == null && columnHeader == null) return position;
        long repeated =
                (rowHeader == null ? 0L : rowHeader.length()) + (columnHeader == null ? 0L : columnHeader.length());
        budget.spend(repeated * (lines + 1L));
        return (rowHeader == null ? "Row " + (row + 1) : rowHeader)
                + " × "
                + (columnHeader == null ? "column " + (column + 1) : columnHeader);
    }

    private static SnapshotIndex.Element connector(
            JsonNode element, String id, @Nullable String parent, Map<String, JsonNode> byId, Names names) {
        String text = string(element, "text");
        FigmaBoard.freeEnds(element);
        // Every line of the label, on one line: the member previewed all of it.
        String joined = String.join(
                " ",
                FigmaText.lines(text).stream().filter(line -> !line.isEmpty()).toList());
        String label = joined.isEmpty() ? "Connector" : "Connector “" + joined + "”";
        String from = names.end(nullableId(element, "from", byId));
        String to = names.end(nullableId(element, "to", byId));
        return new SnapshotIndex.Element(
                id, "figma.connector", label, parent, List.of(label + " from " + from + " to " + to));
    }

    /**
     * The limitations that a review must know. {@code NOT_PLACED} counts exactly the notes that name tables, so a
     * document cannot name them and drop the limitation that keeps a review from reading their cells as empty.
     */
    private static List<SnapshotIndex.Limitation> limitations(JsonNode limitations, int notPlaced) {
        if (!limitations.isArray()) throw refused(SnapshotRefusal.MALFORMED);
        int counted = 0;
        var seen = new HashSet<String>();
        var read = new ArrayList<SnapshotIndex.Limitation>();
        for (JsonNode limitation : limitations) {
            if (!limitation.isObject()) throw refused(SnapshotRefusal.MALFORMED);
            requireKeys(limitation, Set.of("code", "count"), Set.of("nodeTypes"));
            String code = string(limitation, "code");
            int count = count(limitation, "count");
            if (!LIMITATION_CODES.contains(code) || count < 1 || !seen.add(code))
                throw refused(SnapshotRefusal.MALFORMED);
            if (limitation.has("nodeTypes")) checkNodeTypes(limitation.path("nodeTypes"), count);
            if (NOT_PLACED.equals(code)) counted = count;
            read.add(new SnapshotIndex.Limitation(code, count));
        }
        if (counted != notPlaced) throw refused(SnapshotRefusal.MALFORMED);
        return read;
    }

    /**
     * Older captures have totals only. The stored breakdown explains the total, but only the limitation code
     * determines what a review may conclude. An unfamiliar node type must not weaken that limit.
     */
    private static void checkNodeTypes(JsonNode nodeTypes, int expected) {
        if (!nodeTypes.isObject()) throw refused(SnapshotRefusal.MALFORMED);
        long total = 0;
        for (String type : nodeTypes.propertyNames()) {
            if (!NODE_TYPE.matcher(type).matches()) throw refused(SnapshotRefusal.MALFORMED);
            int amount = count(nodeTypes, type);
            if (amount < 1) throw refused(SnapshotRefusal.MALFORMED);
            total += amount;
        }
        if (total != expected) throw refused(SnapshotRefusal.MALFORMED);
    }

    /**
     * Exactly these keys and any of the optional ones: a missing key is malformed, an unpublished one is an unknown
     * field.
     */
    private static void requireKeys(JsonNode object, Set<String> keys, Set<String> optional) {
        var names = Set.copyOf(object.propertyNames());
        if (!names.stream().allMatch(name -> keys.contains(name) || optional.contains(name)))
            throw refused(SnapshotRefusal.UNKNOWN_FIELD);
        if (!names.containsAll(keys)) throw refused(SnapshotRefusal.MALFORMED);
    }

    private static String string(JsonNode object, String key) {
        JsonNode value = object.path(key);
        if (!value.isString()) throw refused(SnapshotRefusal.MALFORMED);
        return value.stringValue();
    }

    /** An element id, or null. An id that the document does not hold is malformed: the plugin writes none. */
    private static @Nullable String nullableId(JsonNode object, String key, Map<String, JsonNode> byId) {
        JsonNode value = object.path(key);
        if (value.isNull()) return null;
        String id = string(object, key);
        if (!byId.containsKey(id)) throw refused(SnapshotRefusal.MALFORMED);
        return id;
    }

    private static int count(JsonNode object, String key) {
        JsonNode value = object.path(key);
        if (!value.isInt() || value.intValue() < 0) throw refused(SnapshotRefusal.MALFORMED);
        return value.intValue();
    }

    private static boolean bool(JsonNode object, String key) {
        JsonNode value = object.path(key);
        if (!value.isBoolean()) throw refused(SnapshotRefusal.MALFORMED);
        return value.booleanValue();
    }

    private static SnapshotRefusedException refused(SnapshotRefusal refusal) {
        return new SnapshotRefusedException(refusal);
    }
}
