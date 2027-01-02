package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A board's structure for practice scripts, read from the same document as its {@link SnapshotIndex} and with the same
 * element ids: which element holds which, a table's grid with the notes placed on it, and where each connector ends.
 * It holds no layout, colour or author. Every relation comes from the document's own fields, never from a text.
 */
public record SnapshotBoard(List<Node> elements, List<SnapshotIndex.Limitation> limitations) {
    public SnapshotBoard {
        elements = List.copyOf(elements);
        limitations = List.copyOf(limitations);
    }

    public sealed interface Node permits Section, Table, Cell, Note, Connector {
        String id();

        @Nullable
        String parent();
    }

    public record Section(String id, @Nullable String parent, String name) implements Node {}

    public record Table(
            String id, @Nullable String parent, int rows, int columns, boolean headerRow, boolean headerColumn)
            implements Node {}

    public record Cell(String id, String parent, int row, int column, String text) implements Node {}

    /**
     * A sticky note, a shape with text or a text.
     *
     * @param kind {@code sticky}, {@code shape} or {@code text}
     * @param cell the one cell that holds the note, or null
     * @param tables the tables that the note lies over without a cell; empty for a placed note and one off every table
     */
    public record Note(
            String id,
            String kind,
            @Nullable String parent,
            String text,
            @Nullable String cell,
            List<String> tables) implements Node {
        public Note {
            tables = List.copyOf(tables);
        }
    }

    public record Connector(String id, @Nullable String parent, String text, End from, End to) implements Node {}

    /**
     * Where a connector ends: at an element of the board, attached to nothing, or at something outside the board. An end
     * that the document does not say is free counts as outside, so a script never reads it as leading nowhere.
     */
    public record End(EndKind kind, @Nullable String element) {
        public End {
            if ((kind == EndKind.ELEMENT) != (element != null))
                throw new IllegalArgumentException("Only an end at an element names it");
        }
    }

    public enum EndKind {
        ELEMENT,
        FREE,
        OUTSIDE
    }
}
