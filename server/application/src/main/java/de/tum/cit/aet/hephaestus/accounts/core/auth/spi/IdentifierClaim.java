package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class IdentifierClaim {

    private IdentifierClaim() {}

    /** Trim and lowercase ASCII letters. Empty, long or malformed values count as absent. */
    public static Optional<String> normalize(@Nullable String raw) {
        if (raw == null || raw.codePoints().anyMatch(Character::isISOControl)) {
            return Optional.empty();
        }
        String value = raw.strip();
        if (value.isEmpty()
                || value.codePointCount(0, value.length()) > 64
                || value.codePoints()
                        .anyMatch(c -> Character.isWhitespace(c)
                                || Character.isSpaceChar(c)
                                || Character.getType(c) == Character.SURROGATE)) {
            return Optional.empty();
        }
        char[] normalized = value.toCharArray();
        for (int i = 0; i < normalized.length; i++) {
            char current = normalized[i];
            if (current >= 'A' && current <= 'Z') {
                normalized[i] = Character.toLowerCase(current);
            }
        }
        return Optional.of(new String(normalized));
    }
}
