package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A selection inside a part: lines of a file, words of a text, a region of a node, or a cell of a table. The
 * components are the columns of a row of evidence.
 *
 * @param x the left edge of a region, in the units of the tool, from the left edge of the part
 * @param row the row of a cell, from 1
 */
@NamedInterface(name = "integrations", propagate = false)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Location(
        @Nullable Side side,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable String quote,
        @Nullable String quoteBefore,
        @Nullable String quoteAfter,
        @Nullable Double x,
        @Nullable Double y,
        @Nullable Double width,
        @Nullable Double height,
        @Nullable Integer row,
        @Nullable Integer column) {
    /** The file before the change, which exists only at the base commit, or the file after it. */
    @NamedInterface(name = "integrations", propagate = false)
    public enum Side {
        OLD,
        NEW
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Form {
        LINES,
        TEXT,
        REGION,
        CELL
    }

    public Location {
        boolean lines = side != null || startLine != null || endLine != null;
        if (lines && (side == null || startLine == null || endLine == null || startLine < 1 || endLine < startLine))
            throw new IllegalArgumentException("Lines need a side, a first and a last line");
        if (quote == null ? quoteBefore != null || quoteAfter != null : quote.isBlank())
            throw new IllegalArgumentException("Text needs a quote");
        boolean region = x != null || y != null || width != null || height != null;
        // A region without a size is a point, such as the pin of a comment.
        if (region
                && (x == null
                        || y == null
                        || (width == null) != (height == null)
                        || !finite(x, y, width, height)
                        || (width != null && (width < 0 || height < 0))))
            throw new IllegalArgumentException("A region needs a point, and a width with a height");
        boolean cell = row != null || column != null;
        if (cell && (row == null || column == null || row < 1 || column < 1))
            throw new IllegalArgumentException("A cell needs a row and a column");
        if (!lines && quote == null && !region && !cell) throw new IllegalArgumentException("Empty location");
    }

    private static boolean finite(@Nullable Double... values) {
        for (var value : values) if (value != null && !Double.isFinite(value)) return false;
        return true;
    }

    public static Location lines(Side side, int startLine, int endLine) {
        return new Location(side, startLine, endLine, null, null, null, null, null, null, null, null, null);
    }

    public static Location text(String quote) {
        return text(quote, null, null);
    }

    public static Location text(String quote, @Nullable String before, @Nullable String after) {
        return new Location(null, null, null, quote, before, after, null, null, null, null, null, null);
    }

    public static Location point(double x, double y) {
        return new Location(null, null, null, null, null, null, x, y, null, null, null, null);
    }

    public static Location region(double x, double y, double width, double height) {
        return new Location(null, null, null, null, null, null, x, y, width, height, null, null);
    }

    public static Location cell(int row, int column) {
        return new Location(null, null, null, null, null, null, null, null, null, null, row, column);
    }

    @JsonIgnore
    public Set<Form> forms() {
        var forms = EnumSet.noneOf(Form.class);
        if (side != null) forms.add(Form.LINES);
        if (quote != null) forms.add(Form.TEXT);
        if (x != null) forms.add(Form.REGION);
        if (row != null) forms.add(Form.CELL);
        return forms;
    }

    /** A location can hold private words, so a log line names only its forms. */
    @Override
    public String toString() {
        return "Location" + forms();
    }
}
