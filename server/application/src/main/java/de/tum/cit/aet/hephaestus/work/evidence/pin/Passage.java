package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.HiddenCharacters;
import java.util.ArrayList;
import java.util.List;

/**
 * A part of a text that one page can hold. It ends at a line end. Only a line that is longer than a page is itself split,
 * and then each part has the number of that line.
 */
record Passage(int from, String text) {
    static final int MAX_CHARS = 128 * 1024;
    /** Smaller than one answer, so that a mark for each hidden character still leaves a page that can be sent. */
    private static final int PART_CHARS = 32 * 1024;

    int to() {
        return from + (int) text.chars().filter(c -> c == '\n').count();
    }

    static List<Passage> of(String text, int from) {
        if (text.length() <= PART_CHARS || HiddenCharacters.mark(text).length() <= MAX_CHARS)
            return List.of(new Passage(from, text));
        var parts = new ArrayList<Passage>();
        int line = from;
        int at = 0;
        while (text.length() - at > PART_CHARS) {
            int limit = at + PART_CHARS;
            int end = text.lastIndexOf('\n', limit);
            boolean whole = end >= at;
            if (!whole) end = Character.isLowSurrogate(text.charAt(limit)) ? limit - 1 : limit;
            var part = new Passage(line, text.substring(at, end));
            parts.add(part);
            line = part.to() + (whole ? 1 : 0);
            at = end + (whole ? 1 : 0);
        }
        parts.add(new Passage(line, text.substring(at)));
        return parts;
    }
}
