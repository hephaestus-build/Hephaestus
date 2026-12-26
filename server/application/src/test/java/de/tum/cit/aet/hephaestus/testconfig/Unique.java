package de.tum.cit.aet.hephaestus.testconfig;

import java.util.concurrent.atomic.AtomicLong;

/** Ids that no other test has. The database keeps the rows of earlier tests, so a random id from a small range repeats. */
public final class Unique {

    // Below 2^53, so that a JSON reader keeps every digit.
    private static final AtomicLong IDS = new AtomicLong(System.currentTimeMillis() * 1_000);

    private Unique() {}

    /** An id as a provider gives it. */
    public static long id() {
        return IDS.incrementAndGet();
    }
}
