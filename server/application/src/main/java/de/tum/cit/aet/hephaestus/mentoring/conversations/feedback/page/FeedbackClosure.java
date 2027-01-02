package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackClosedBy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How a piece of practice-page feedback stopped being open: resolved by the work or by the developer, or closed
 * because its practice changed its review criteria or the developer disagrees, whichever came first
 * ({@code docs/user/practice-profile.mdx} § Card states).
 */
public record FeedbackClosure(Instant at, FeedbackClosedBy by) {

    /**
     * The closure that a review and the profile read. A disagreement is not in it: it changes neither what a later
     * review may send nor what the profile shows.
     */
    public static @Nullable FeedbackClosure of(
            @Nullable Instant resolvedByWorkAt,
            @Nullable Instant resolvedByDeveloperAt,
            @Nullable Instant practiceChangedAt) {
        return onOwnPage(resolvedByWorkAt, resolvedByDeveloperAt, practiceChangedAt, null);
    }

    /** The closure that the developer's own page shows, where a standing disagreement also closes the card. */
    static @Nullable FeedbackClosure onOwnPage(
            @Nullable Instant resolvedByWorkAt,
            @Nullable Instant resolvedByDeveloperAt,
            @Nullable Instant practiceChangedAt,
            @Nullable Instant disagreedAt) {
        List<FeedbackClosure> happened = new ArrayList<>(4);
        if (resolvedByWorkAt != null) {
            happened.add(new FeedbackClosure(resolvedByWorkAt, FeedbackClosedBy.WORK));
        }
        if (resolvedByDeveloperAt != null) {
            happened.add(new FeedbackClosure(resolvedByDeveloperAt, FeedbackClosedBy.DEVELOPER));
        }
        if (practiceChangedAt != null) {
            happened.add(new FeedbackClosure(practiceChangedAt, FeedbackClosedBy.PRACTICE_CHANGED));
        }
        if (disagreedAt != null) {
            happened.add(new FeedbackClosure(disagreedAt, FeedbackClosedBy.DISAGREED));
        }
        return happened.stream()
                .min(Comparator.comparing(FeedbackClosure::at).thenComparing(FeedbackClosure::by))
                .orElse(null);
    }
}
