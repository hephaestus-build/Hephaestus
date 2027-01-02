package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/**
 * Where a problem is, or where a text stands on the work.
 *
 * @param end the last line, if it is more than one
 */
public record Where(
        String path, @Nullable Integer line, @Nullable Integer end) {
    /** One stored text: line, end and path. The path is last because it may hold any character. */
    String text() {
        return (line == null ? "" : line) + ":" + (end == null ? "" : end) + ":" + path;
    }

    static Where parse(String text) {
        String[] parts = text.split(":", 3);
        return new Where(parts[2], number(parts[0]), number(parts[1]));
    }

    private static @Nullable Integer number(String text) {
        return text.isEmpty() ? null : Integer.valueOf(text);
    }
}
