package de.tum.cit.aet.hephaestus.platform.web;

import java.time.DateTimeException;
import java.time.Instant;

/** The time in a cursor that a client handed back. */
public final class CursorTime {

    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999999Z");

    private CursorTime() {}

    /** Refuses a time that PostgreSQL cannot hold, because the query would fail on it: no list has such a position. */
    public static Instant parse(String text) {
        var at = Instant.parse(text);
        if (at.isBefore(Instant.EPOCH) || at.isAfter(LATEST)) {
            throw new DateTimeException("The time is outside the range of a list");
        }
        return at;
    }
}
