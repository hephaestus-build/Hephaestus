package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusedException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The typed board of a {@code figma-selection/1} document that {@link FigmaSelectionIndexer#index} has checked. It
 * reads each relation from the document's own fields, so it checks nothing that the index checked before it.
 */
final class FigmaBoard {
    /** A connector names its null ends that are attached to nothing. Any other null end is attached outside. */
    private static final Set<String> CONNECTOR_ENDS = Set.of("from", "to");

    private FigmaBoard() {}

    static SnapshotBoard of(JsonNode elements, List<SnapshotIndex.Limitation> limitations) {
        var nodes = new ArrayList<SnapshotBoard.Node>();
        for (JsonNode element : elements) nodes.add(node(element));
        return new SnapshotBoard(nodes, limitations);
    }

    /**
     * The ends that a connector names as attached to nothing: each one once, and each one null. Older documents name
     * none, so each of their null ends reads as outside.
     */
    static Set<String> freeEnds(JsonNode connector) {
        if (!connector.has("freeEnds")) return Set.of();
        JsonNode listed = connector.path("freeEnds");
        if (!listed.isArray() || listed.isEmpty()) throw new SnapshotRefusedException(SnapshotRefusal.MALFORMED);
        var free = new HashSet<String>();
        for (JsonNode end : listed) {
            if (!end.isString()
                    || !CONNECTOR_ENDS.contains(end.stringValue())
                    || !connector.path(end.stringValue()).isNull()
                    || !free.add(end.stringValue())) throw new SnapshotRefusedException(SnapshotRefusal.MALFORMED);
        }
        return Set.copyOf(free);
    }

    private static SnapshotBoard.Node node(JsonNode element) {
        String id = element.path("id").stringValue();
        @Nullable
        String parent =
                element.path("parent").isNull() ? null : element.path("parent").stringValue();
        String kind = element.path("kind").stringValue();
        return switch (kind) {
            case "section" ->
                new SnapshotBoard.Section(id, parent, element.path("name").stringValue());
            case "table" ->
                new SnapshotBoard.Table(
                        id,
                        parent,
                        element.path("rows").intValue(),
                        element.path("columns").intValue(),
                        element.path("headerRow").booleanValue(),
                        element.path("headerColumn").booleanValue());
            case "cell" ->
                new SnapshotBoard.Cell(
                        id,
                        element.path("parent").stringValue(),
                        element.path("row").intValue(),
                        element.path("column").intValue(),
                        text(element));
            case "connector" -> {
                Set<String> free = freeEnds(element);
                yield new SnapshotBoard.Connector(
                        id, parent, text(element), end(element, "from", free), end(element, "to", free));
            }
            default -> {
                var tables = new ArrayList<String>();
                element.path("tables").forEach(table -> tables.add(table.stringValue()));
                yield new SnapshotBoard.Note(
                        id,
                        kind,
                        parent,
                        text(element),
                        element.has("cell") ? element.path("cell").stringValue() : null,
                        tables);
            }
        };
    }

    private static String text(JsonNode element) {
        return element.path("text").stringValue();
    }

    private static SnapshotBoard.End end(JsonNode connector, String end, Set<String> free) {
        if (!connector.path(end).isNull())
            return new SnapshotBoard.End(
                    SnapshotBoard.EndKind.ELEMENT, connector.path(end).stringValue());
        return new SnapshotBoard.End(
                free.contains(end) ? SnapshotBoard.EndKind.FREE : SnapshotBoard.EndKind.OUTSIDE, null);
    }
}
