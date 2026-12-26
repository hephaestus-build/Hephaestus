package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewOccasions.Open;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReviewWindows {
    private final Clock clock;
    private final ItemEventTiming properties;

    /**
     * When the quiet window of these occasions closes: one window after the newest joined, and at most one cap after
     * the first joined. An occasion joins when it first waits in the window; one recorded or waiting for another reason
     * joins now.
     */
    public Instant windowCloses(ItemKind kind, List<Open> window) {
        Instant now = clock.instant();
        Instant first = now;
        Instant last = null;
        for (var event : window) {
            Instant joined = inWindow(event) ? event.decidedAt() : now;
            if (joined.isBefore(first)) first = joined;
            if (last == null || joined.isAfter(last)) last = joined;
        }
        if (last == null) return now;
        var closes = last.plus(quietWindow(kind));
        var cap = first.plus(quietWindowCap(kind));
        return closes.isBefore(cap) ? closes : cap;
    }

    private static boolean inWindow(Open event) {
        return event.state() == ItemEventState.WAITING
                && (event.reason() == ReviewRequestReason.QUIET_WINDOW
                        || event.reason() == ReviewRequestReason.REVIEW_IN_PROGRESS);
    }

    /** How long a quiet window stays open after its newest occasion. */
    public Duration quietWindow(ItemKind kind) {
        return properties.quietWindowFor(kind);
    }

    /** The longest an item's quiet window stays open, counted from its first occasion. */
    public Duration quietWindowCap(ItemKind kind) {
        return properties.quietWindowCapFor(kind);
    }
}
