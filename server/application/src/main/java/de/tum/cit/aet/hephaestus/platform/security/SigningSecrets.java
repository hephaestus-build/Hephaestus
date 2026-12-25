package de.tum.cit.aet.hephaestus.platform.security;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The secrets that a provider may have signed a request with: the current one and, during a rotation, the previous one.
 * The previous one ends at a time that the configuration sets, so a rotation that nobody finishes does not keep an old
 * key valid.
 */
public final class SigningSecrets {

    /**
     * One week to change each webhook at the provider, the three days in which GitHub can redeliver, and some days
     * spare: docs/admin/secret-custody.mdx § End time of a previous secret.
     */
    static final Duration MAX_OVERLAP = Duration.ofDays(14);

    private final byte[] current;
    private final byte @Nullable [] previous;
    private final Instant previousUntil;
    private final Clock clock;

    /**
     * @param previousName the environment variable of the previous secret; its end time has the suffix {@code _UNTIL}
     * @param previous blank for none, so a blank value never verifies anything
     * @param previousUntil an ISO-8601 instant. A time in the past is valid: a restart after the rotation must succeed
     */
    public SigningSecrets(
            String previousName,
            String current,
            @Nullable String previous,
            @Nullable String previousUntil,
            Clock clock) {
        this.current = current.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
        if (previous == null || previous.isBlank()) {
            this.previous = null;
            this.previousUntil = Instant.MIN;
            return;
        }
        if (previous.equals(current)) {
            throw new IllegalStateException(previousName + " must differ from the current secret");
        }
        this.previous = previous.getBytes(StandardCharsets.UTF_8);
        this.previousUntil =
                endTime(previousName, previousUntil, clock.instant().plus(MAX_OVERLAP));
    }

    /** The secrets that verify a request now. */
    public List<byte[]> accepted() {
        byte[] old = previous;
        return old == null || !clock.instant().isBefore(previousUntil) ? List.of(current) : List.of(current, old);
    }

    private static Instant endTime(String previousName, @Nullable String value, Instant latest) {
        try {
            Instant end = value == null ? null : Instant.parse(value.strip());
            if (end != null && !end.isAfter(latest)) {
                return end;
            }
        } catch (DateTimeParseException ignored) {
            // The message below says what to set.
        }
        throw new IllegalStateException(previousName + " needs an end time: set " + previousName
                + "_UNTIL to a UTC time at most " + MAX_OVERLAP.toDays()
                + " days ahead, such as 2027-01-31T12:00:00Z, or remove " + previousName);
    }
}
