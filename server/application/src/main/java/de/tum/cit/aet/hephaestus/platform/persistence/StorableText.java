package de.tum.cit.aet.hephaestus.platform.persistence;

import java.nio.charset.StandardCharsets;

/**
 * Text that PostgreSQL can store: a {@code text}, {@code varchar} or {@code jsonb} value refuses NUL, and UTF-8
 * has no unpaired surrogate. A runner's output or a request body can hold either. The driver stores a lone surrogate
 * as a question mark, and PostgreSQL refuses a null character, which fails the transaction that holds it. This is the
 * one home of that rule.
 */
public final class StorableText {

    private StorableText() {}

    /** A fresh encoder per call, because a {@code CharsetEncoder} is not thread-safe. */
    public static boolean isStorable(String text) {
        return text.indexOf('\u0000') < 0 && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }
}
