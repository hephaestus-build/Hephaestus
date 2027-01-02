package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Outline places a comment at the first match. Never choose between repeated passages on the reader's behalf. */
record OutlinePassage(String text, String prefix, String suffix) {
    private static final int CONTEXT = 32;

    static Optional<OutlinePassage> locate(@Nullable String body, @Nullable String quote) {
        if (body == null || quote == null || quote.isBlank()) return Optional.empty();
        int start = body.indexOf(quote);
        if (start < 0 || body.indexOf(quote, start + 1) >= 0) return Optional.empty();
        int end = start + quote.length();
        // Keep the immediate context within the paragraph. A code point can take two UTF-16 units.
        int left = start;
        int right = end;
        for (int i = 0; i < CONTEXT && left > 0 && body.charAt(left - 1) != '\n'; i++)
            left = body.offsetByCodePoints(left, -1);
        for (int i = 0; i < CONTEXT && right < body.length() && body.charAt(right) != '\n'; i++)
            right = body.offsetByCodePoints(right, 1);
        return Optional.of(new OutlinePassage(quote, body.substring(left, start), body.substring(end, right)));
    }

    @Override
    public String toString() {
        return "OutlinePassage[redacted]";
    }
}
