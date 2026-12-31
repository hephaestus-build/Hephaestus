package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;

/** The answer of a step that the plan can refuse. A refusal carries the news that the caller has not read. */
public sealed interface Answer<T> {
    /** The item's number after the step. */
    long n();

    record Done<T>(long n, T value) implements Answer<T> {}

    record Refused<T>(Reason reason, long n, List<News> news) implements Answer<T> {}

    enum Reason {
        /** News arrived on what the text depends on. */
        STALE,
        /** Another send or session has the entry. */
        HELD,
        /** The same person is told this point in the other place. */
        TOLD,
        /** The person wants quiet until a time, and the point is not serious. */
        QUIET,
        /** The text is not about an entry that it says it tells. Nothing was saved or sent. */
        NOT_IN_TEXT,
        /** A problem is left out of a place without a reason. */
        NO_REASON,
        NOT_YOURS,
        NOT_RELEASED,
        UNKNOWN,
    }
}
