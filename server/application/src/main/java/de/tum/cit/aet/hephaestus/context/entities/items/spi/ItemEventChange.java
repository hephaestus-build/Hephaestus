package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * One side of what an event changed in one field: what was there before, or what is there now. A field with more than
 * one old or new content has one change for each. A change without content says that Hephaestus does not hold it.
 *
 * @param field a common name, such as {@code label}, or a name of one tool, such as {@code figma.status}
 * @param value a short administered value, such as a state, a label or a date
 * @param userId a person. A person whom Hephaestus does not know is an unknown change, and is never named in a value
 * @param itemId an item of the same workspace
 */
public record ItemEventChange(
        String field,
        Side side,
        @Nullable String value,
        @Nullable Long userId,
        @Nullable Long itemId) {
    public enum Side {
        OLD,
        NEW
    }

    /** The largest stored value, as UTF-8. */
    public static final int MAX_VALUE_BYTES = 1024;

    private static final Pattern FIELD = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)?");

    public ItemEventChange {
        int contents = (value == null ? 0 : 1) + (userId == null ? 0 : 1) + (itemId == null ? 0 : 1);
        if (field.length() > 64
                || !FIELD.matcher(field).matches()
                || contents > 1
                || (value != null && !fits(value))
                || (userId != null && userId <= 0)
                || (itemId != null && itemId <= 0)) throw new IllegalArgumentException("Invalid change of an event");
    }

    /** A value that is too large is left out and never cut, because a cut value looks whole. */
    public static ItemEventChange value(String field, Side side, String value) {
        return new ItemEventChange(field, side, fits(value) ? value : null, null, null);
    }

    public static ItemEventChange person(String field, Side side, long userId) {
        return new ItemEventChange(field, side, null, userId, null);
    }

    public static ItemEventChange item(String field, Side side, long itemId) {
        return new ItemEventChange(field, side, null, null, itemId);
    }

    /** The field changed, and Hephaestus does not hold this side: a free text, or a person whom it does not know. */
    public static ItemEventChange unknown(String field, Side side) {
        return new ItemEventChange(field, side, null, null, null);
    }

    /** PostgreSQL stores no text with a NUL character. */
    private static boolean fits(String value) {
        return value.indexOf('\0') < 0 && value.getBytes(StandardCharsets.UTF_8).length <= MAX_VALUE_BYTES;
    }
}
