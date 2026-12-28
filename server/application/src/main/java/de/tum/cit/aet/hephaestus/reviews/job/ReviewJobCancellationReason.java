package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "jobs", propagate = false)
public enum ReviewJobCancellationReason {
    DRAIN_GRACEFUL,
    DRAIN_IMMEDIATE,
    BUDGET_EXHAUSTED,
    MODEL_UNAVAILABLE,
    MEMBER_AI_DECLINED,
    PERSON_DATA_ERASED,
    /**
     * No owner attributes the kind of a source that the job reads, so nobody can prove that it holds no restricted
     * person's data. Nothing was erased.
     */
    PERSON_ATTRIBUTION_UNKNOWN,
    CANCELLED_BY_ADMIN,
    CANCELLED_BY_REQUESTER,
    CONTRACT_CHANGED,
    /** The sandbox runtime had no room for the review in time, or the sandbox quota can never hold its sandbox. */
    NO_SANDBOX_ROOM,
    /**
     * A newer occasion of the item waits at another version, or a newer review takes over each of its practices, so the
     * review stopped before it started.
     */
    REPLACED,
    /** The review of the job is of a board, and board reviews are off in the workspace. */
    BOARD_REVIEWS_OFF,
    /** The review scope changed while the review waited, and no longer covers it. Old rows: any review setting changed. */
    STALE_ROLLOUT_REVISION,
    /** A newer occasion replaced the review, and every practice of it waits for a milestone that the occasion is not. */
    SOURCES_MOVED,
    /** The job's review ended before the job ran, for a reason that has no job reason of its own. */
    REVIEW_ENDED;

    /**
     * The job reason for a review that ended before its job ran: a person's cancellation, a replacement, moved sources and
     * changed review settings each keep their own; any other or no recorded stop is {@link #REVIEW_ENDED}.
     */
    public static ReviewJobCancellationReason forEndedReview(@Nullable ReviewStopReason stop) {
        if (stop == null) return REVIEW_ENDED;
        return switch (stop) {
            case CANCELLED -> CANCELLED_BY_REQUESTER;
            case REPLACED -> REPLACED;
            case SOURCES_MOVED -> SOURCES_MOVED;
            case STALE_ROLLOUT_REVISION -> STALE_ROLLOUT_REVISION;
            default -> REVIEW_ENDED;
        };
    }
}
