package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    /**
     * Seconds since the oldest mentor review work of a stage began to wait, by {@code stage}: {@code event}, a sealed
     * review whose event the intake has not opened, and {@code attempt}, a queued review attempt that no runner has
     * claimed. 0 when none waits, NaN before the first read. A failed read keeps the last value and
     * counts as {@link #REVIEW_WAITING_READ_FAILED}.
     */
    public static final String REVIEW_WAITING = "mentor.review.waiting";

    /** Reads of {@link #REVIEW_WAITING} that failed: the gauge then shows the last value that a read gave. */
    public static final String REVIEW_WAITING_READ_FAILED = "mentor.review.waiting.read.failed";

    /** Sealed reviews that the review intake took, by {@code disposition} and {@code reason}. */
    public static final String REVIEW_EVENT = "mentor.review.event";

    /** Review requests that ended, by {@code state}, {@code end_reason} and the {@code work} outcome code. */
    public static final String REVIEW_REQUEST_ENDED = "mentor.review.request.ended";

    /**
     * A step of the mentor's review pass that failed for one owner, by {@code step}: {@code intake}, {@code timeouts},
     * {@code run} or {@code team}. The next pass runs the step again.
     */
    public static final String REVIEW_PASS_FAILURES = "mentor.review.pass.failures";

    /**
     * A review request that the mentor settled, by its work {@code outcome}: the code that the request records, such as
     * {@code SUBMITTED}, {@code NOTHING_TO_SAY} or {@code SUPERSEDED}, and {@code NOT_RUN} for one that failed or ran out
     * of time.
     */
    public static final String REVIEW_OUTCOME = "mentor.review.outcome";

    /**
     * A review call that the model gateway refused, by {@code refusal}: the refusal that ended its attempt ({@code
     * limits_changed}, {@code provider_unavailable}, …), or {@code passing} when a later claim calls again.
     */
    public static final String REVIEW_CALL_REFUSED = "mentor.review.call.refused";

    /**
     * A person's question that ended {@code ALREADY_ANSWERED} because another Slack post already answers its source,
     * by {@code stage}: {@code answer} when its own commit or claim found the source covered, {@code restore} when a
     * restore check found the post that answers it.
     */
    public static final String ALREADY_ANSWERED = "mentor.requests.already.answered";

    private MentorMetrics() {}
}
