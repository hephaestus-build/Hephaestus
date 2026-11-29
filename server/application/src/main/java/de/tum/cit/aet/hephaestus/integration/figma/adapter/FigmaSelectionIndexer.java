package de.tum.cit.aet.hephaestus.integration.figma.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusedException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the {@code figma-selection/1} document that the Figma plugin captures in FigJam. The member previewed exactly
 * this document, so the plugin's preview ({@code figma-plugin/src/preview.ts}) words each element as this class does.
 * Both read the fixture {@code team-review/figma-v1.json}.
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

    private static final ItemKind BOARD = new ItemKind("team.board");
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
    private static final Set<String> LIMITATION_CODES = Set.of("HIDDEN", "EXCLUDED", "NOT_CAPTURED");
    private static final int END_NAME_LENGTH = 40;

    /** Every line break, as the plugin normalizes them: `\n`, `\r\n`, `\r`, `\v`, `\f`, NEL, U+2028 and U+2029. */
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    /** What JavaScript's `trim()` removes, so a header the preview finds blank is blank here too. */
    private static final Pattern EDGE_SPACE = Pattern.compile(
            "^[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+"
                    + "|[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+$");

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
        if (normalized.length > MAX_BYTES) throw refused(SnapshotRefusal.TOO_LARGE);
        JsonNode root = readTree(normalized);
        if (!root.isObject()) throw refused(SnapshotRefusal.MALFORMED);
        JsonNode normalizer = root.path("normalizer");
        if (!normalizer.isString() || !NORMALIZER.equals(normalizer.stringValue()))
            throw refused(SnapshotRefusal.UNSUPPORTED_VERSION);
        requireKeys(root, ROOT_KEYS);
        JsonNode elements = root.path("elements");
        if (!elements.isArray()) throw refused(SnapshotRefusal.MALFORMED);
        if (elements.size() > MAX_ELEMENTS) throw refused(SnapshotRefusal.TOO_LARGE);

        var byId = new HashMap<String, JsonNode>();
        for (JsonNode element : elements) {
            if (!element.isObject()) throw refused(SnapshotRefusal.MALFORMED);
            @Nullable Set<String> keys = ELEMENT_KEYS.get(string(element, "kind"));
            if (keys == null) throw refused(SnapshotRefusal.UNSUPPORTED_CONTENT);
            requireKeys(element, keys);
            String id = string(element, "id");
            if (id.isEmpty()
                    || id.length() > SnapshotIndex.Element.MAX_ID_LENGTH
                    || byId.putIfAbsent(id, element) != null) throw refused(SnapshotRefusal.MALFORMED);
        }
        var indexed = new ArrayList<SnapshotIndex.Element>();
        var seen = new HashSet<String>();
        for (JsonNode element : elements) {
            requireParentBefore(element, seen, byId);
            indexed.add(element(element, byId));
            seen.add(string(element, "id"));
        }
        // Every parent and connector end was checked against the document, and every line was split above.
        return new SnapshotIndex(indexed, limitations(root.path("limitations")));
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

    private static SnapshotIndex.Element element(JsonNode element, Map<String, JsonNode> byId) {
        String id = string(element, "id");
        String kind = string(element, "kind");
        @Nullable String parent = nullableId(element, "parent", byId);
        return switch (kind) {
            case "section" -> {
                String name = string(element, "name");
                yield new SnapshotIndex.Element(
                        id,
                        "figma.section",
                        "Section " + shown(firstLine(name)),
                        parent,
                        prefixed("Section", name, "(no name)"));
            }
            case "table" -> {
                int rows = count(element, "rows");
                int columns = count(element, "columns");
                bool(element, "headerRow");
                bool(element, "headerColumn");
                String size = plural(rows, "row") + " × " + plural(columns, "column");
                yield new SnapshotIndex.Element(id, "figma.table", "Table, " + size, parent, List.of("Table, " + size));
            }
            case "cell" -> cell(element, id, parent, byId);
            case "connector" -> connector(element, id, parent, byId);
            default -> {
                String name = textName(kind);
                yield new SnapshotIndex.Element(
                        id, "figma." + kind, name, parent, prefixed(name, string(element, "text"), "(no text)"));
            }
        };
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
            JsonNode element, String id, @Nullable String parent, Map<String, JsonNode> byId) {
        int row = count(element, "row");
        int column = count(element, "column");
        if (parent == null) throw refused(SnapshotRefusal.MALFORMED);
        @Nullable JsonNode table = byId.get(parent);
        if (table == null
                || !"table".equals(string(table, "kind"))
                || row >= count(table, "rows")
                || column >= count(table, "columns")
                || !id.equals(parent + "/" + row + "/" + column)) throw refused(SnapshotRefusal.MALFORMED);
        String label = cellLabel(table, parent, row, column, byId);
        String text = string(element, "text");
        // An empty position whose capture is complete is the single line "(empty)", so a gap can be cited.
        List<String> lines = text.isEmpty() ? List.of("(empty)") : prefixed(label, text, "");
        return new SnapshotIndex.Element(id, "figma.cell", label, parent, lines);
    }

    /**
     * "row header × column header" where the member confirmed headers, the position otherwise. A header is read only
     * from this document, so a label never shows a cell that the member left out.
     */
    private static String cellLabel(JsonNode table, String tableId, int row, int column, Map<String, JsonNode> byId) {
        String position = "Row " + (row + 1) + ", column " + (column + 1);
        // A header cell is named by its position: the corner is not its header.
        if ((bool(table, "headerRow") && row == 0) || (bool(table, "headerColumn") && column == 0)) return position;
        @Nullable
        String rowHeader =
                bool(table, "headerColumn") && column > 0 ? headerText(byId.get(tableId + "/" + row + "/0")) : null;
        @Nullable
        String columnHeader =
                bool(table, "headerRow") && row > 0 ? headerText(byId.get(tableId + "/0/" + column)) : null;
        if (rowHeader == null && columnHeader == null) return position;
        return (rowHeader == null ? "Row " + (row + 1) : rowHeader)
                + " × "
                + (columnHeader == null ? "column " + (column + 1) : columnHeader);
    }

    private static @Nullable String headerText(@Nullable JsonNode cell) {
        if (cell == null || !"cell".equals(string(cell, "kind"))) return null;
        // The first line, trimmed: a header whose first line is blank names nothing, so the position names the cell.
        String first = EDGE_SPACE.matcher(firstLine(string(cell, "text"))).replaceAll("");
        return first.isEmpty() ? null : first;
    }

    private static SnapshotIndex.Element connector(
            JsonNode element, String id, @Nullable String parent, Map<String, JsonNode> byId) {
        String text = string(element, "text");
        // Every line of the label, on one line: the member previewed all of it.
        String joined =
                String.join(" ", lines(text).filter(line -> !line.isEmpty()).toList());
        String label = joined.isEmpty() ? "Connector" : "Connector “" + joined + "”";
        String from = endName(nullableId(element, "from", byId), byId);
        String to = endName(nullableId(element, "to", byId), byId);
        return new SnapshotIndex.Element(
                id, "figma.connector", label, parent, List.of(label + " from " + from + " to " + to));
    }

    /** A connector end, by its element's first line. An end without an element holds no content. */
    private static String endName(@Nullable String id, Map<String, JsonNode> byId) {
        @Nullable JsonNode end = id == null ? null : byId.get(id);
        // Outside the selection, left out, or attached to no node: the document holds nothing there.
        if (end == null) return "nothing in the selection";
        String kind = string(end, "kind");
        String words = switch (kind) {
            case "section" -> string(end, "name");
            case "table" -> "";
            default -> string(end, "text");
        };
        String first = firstLine(words);
        if (first.isEmpty()) return "a " + kind;
        // Cut by code points, as the preview does, so a character outside the Basic Multilingual Plane stays whole.
        boolean longer = first.codePointCount(0, first.length()) > END_NAME_LENGTH;
        return "“" + (longer ? first.substring(0, first.offsetByCodePoints(0, END_NAME_LENGTH - 1)) + "…" : first)
                + "”";
    }

    private static List<SnapshotIndex.Limitation> limitations(JsonNode limitations) {
        if (!limitations.isArray()) throw refused(SnapshotRefusal.MALFORMED);
        var seen = new HashSet<String>();
        var read = new ArrayList<SnapshotIndex.Limitation>();
        for (JsonNode limitation : limitations) {
            if (!limitation.isObject()) throw refused(SnapshotRefusal.MALFORMED);
            requireKeys(limitation, Set.of("code", "count"));
            String code = string(limitation, "code");
            int count = count(limitation, "count");
            if (!LIMITATION_CODES.contains(code) || count < 1 || !seen.add(code))
                throw refused(SnapshotRefusal.MALFORMED);
            read.add(new SnapshotIndex.Limitation(code, count));
        }
        return read;
    }

    /** Exactly these keys: a missing one is malformed, an unpublished one is an unknown field. */
    private static void requireKeys(JsonNode object, Set<String> keys) {
        var names = Set.copyOf(object.propertyNames());
        if (!keys.containsAll(names)) throw refused(SnapshotRefusal.UNKNOWN_FIELD);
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

    /** One line for each line of the text, each with its name, so a cited line says what it is. */
    private static List<String> prefixed(String name, String text, String whenEmpty) {
        if (text.isEmpty()) return List.of(name + ": " + whenEmpty);
        return lines(text).map(line -> name + ": " + line).toList();
    }

    private static Stream<String> lines(String text) {
        return LINE_BREAK.splitAsStream(text);
    }

    /** The first line, ended by any line break, so a label never holds one. */
    private static String firstLine(String text) {
        return lines(text).findFirst().orElse("");
    }

    private static String shown(String text) {
        return text.isEmpty() ? "(no name)" : text;
    }

    private static String plural(int count, String noun) {
        // Grouped, as the preview writes it: "1,000 rows".
        return String.format(Locale.ROOT, "%,d", count) + " " + noun + (count == 1 ? "" : "s");
    }

    private static SnapshotRefusedException refused(SnapshotRefusal refusal) {
        return new SnapshotRefusedException(refusal);
    }
}
