package de.tum.cit.aet.hephaestus.platform.security;

import org.jspecify.annotations.Nullable;

/** What a configured secret must be before the server uses it. A refused value stops the start and is not in the message. */
public final class SecretRules {
    /** Minimum HMAC-SHA256 secret length recommended by NIST SP 800-107. */
    public static final int MIN_LENGTH = 32;

    private SecretRules() {}

    public static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public static void requireLength(String name, @Nullable String value) {
        if (value != null && value.length() < MIN_LENGTH) {
            throw new IllegalArgumentException(name + " must be at least " + MIN_LENGTH + " characters");
        }
    }

    /**
     * {@code previous}, or null when it is blank: a blank value must never verify anything. It stays accepted beside
     * {@code current} during a rotation, so it needs a current value that is another one.
     */
    public static @Nullable String previous(
            String name, @Nullable String previous, String currentName, @Nullable String current) {
        String value = blankToNull(previous);
        if (value == null) {
            return null;
        }
        requireLength(name, value);
        if (blankToNull(current) == null) {
            throw new IllegalArgumentException(name + " requires " + currentName);
        }
        if (value.equals(current)) {
            throw new IllegalArgumentException(name + " must differ from " + currentName);
        }
        return value;
    }
}
