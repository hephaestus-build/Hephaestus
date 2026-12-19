package de.tum.cit.aet.hephaestus.delivery.practices.spi;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import java.time.Duration;
import java.time.Instant;

/**
 * How long after its review's seal a copy on the work may start its first write. A copy that a review's seal sends on
 * its own and that has not started by then never posts: it ends {@link FeedbackStopReason#DEADLINE_PASSED}. A copy that
 * a person approves, repairs or retries has no deadline.
 */
public final class OnWorkCopyDeadline {
    public static final Duration AFTER_SEAL = Duration.ofHours(2);

    private OnWorkCopyDeadline() {}

    public static Instant of(Instant sealedAt) {
        return sealedAt.plus(AFTER_SEAL);
    }
}
