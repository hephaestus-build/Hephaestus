package de.tum.cit.aet.hephaestus.accounts.account.authority.spi;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * An authority guard as one read found it. {@link Held}: the row is share-locked until the caller's transaction ends,
 * and it proves the authority. {@link Missing}: no such authority. {@link Busy}: a writer holds the row, and the read
 * skipped it without waiting. A busy read raises no error, so the caller's transaction stays usable and can read again.
 */
public sealed interface Hold<T> {
    /** The value under the row lock. */
    record Held<T>(T value) implements Hold<T> {}

    /** No authority to hold: the row is missing or does not prove the authority. */
    record Missing<T>() implements Hold<T> {}

    /** A writer holds the row. */
    record Busy<T>() implements Hold<T> {}

    static <T> Hold<T> missing() {
        return new Missing<>();
    }

    /**
     * The result of a {@code FOR SHARE SKIP LOCKED} read: the locked value, else busy while a plain read still finds the
     * authority that the lock skipped, else missing.
     */
    static <T> Hold<T> skipped(Optional<T> locked, BooleanSupplier stillThere) {
        if (locked.isPresent()) return new Held<>(locked.get());
        return stillThere.getAsBoolean() ? new Busy<>() : new Missing<>();
    }
}
