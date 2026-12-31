package de.tum.cit.aet.hephaestus.mentoring.conversation;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Parses the provider timestamp stored on Slack messages and the effects that answer them. */
public final class SlackMessageTime {
    private static final int MICROS_DIGITS = 6;
    private static final long MICROS_PER_SECOND = 1_000_000L;

    private SlackMessageTime() {}

    /** The instant named by a Slack message timestamp, or null when it is absent or malformed. */
    public static @Nullable Instant toInstant(@Nullable String ts) {
        Long micros = toEpochMicros(ts);
        return micros == null
                ? null
                : Instant.ofEpochSecond(micros / MICROS_PER_SECOND, (micros % MICROS_PER_SECOND) * 1_000L);
    }

    /** Epoch microseconds for a Slack {@code ts}, or {@code null} when it is absent or malformed. */
    public static @Nullable Long toEpochMicros(@Nullable String ts) {
        if (ts == null || ts.isBlank()) {
            return null;
        }
        int dot = ts.indexOf('.');
        String secondsPart = dot < 0 ? ts : ts.substring(0, dot);
        String microsPart = dot < 0 ? "" : ts.substring(dot + 1);
        if (microsPart.length() > MICROS_DIGITS) {
            return null;
        }
        try {
            long seconds = Long.parseLong(secondsPart);
            long micros = microsPart.isEmpty() ? 0L : Long.parseLong(microsPart);
            // "12.5" is 500000µs, not 5µs — Slack always sends 6 digits, but pad defensively.
            for (int i = microsPart.length(); i < MICROS_DIGITS; i++) {
                micros *= 10;
            }
            if (seconds < 0 || micros < 0) {
                return null;
            }
            return Math.addExact(Math.multiplyExact(seconds, MICROS_PER_SECOND), micros);
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }
}
