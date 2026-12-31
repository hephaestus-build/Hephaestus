package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** The answer of a step that the plan can refuse. A refusal carries the news that the caller has not read. */
public sealed interface Answer<T> {
    /** The item's number after the step. */
    long n();

    record Done<T>(long n, T value) implements Answer<T> {}

    /** @param why the reason in words, where the caller cannot tell it from {@code reason} and {@code news} */
    record Refused<T>(
            Reason reason,
            long n,
            List<News> news,
            @Nullable String why) implements Answer<T> {
        public Refused(Reason reason, long n, List<News> news) {
            this(reason, n, news, null);
        }
    }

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
        /** It may not be said on the work now, or the tool takes no such action. Nothing was sent. */
        NOT_ALLOWED,
        /** A problem is left out of a place without a reason. */
        NO_REASON,
        NOT_YOURS,
        NOT_RELEASED,
        UNKNOWN,
    }
}
