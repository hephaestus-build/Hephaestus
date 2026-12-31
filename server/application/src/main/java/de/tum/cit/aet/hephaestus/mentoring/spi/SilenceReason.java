package de.tum.cit.aet.hephaestus.mentoring.spi;

/**
 * Why Hephaestus gave no feedback on the work, or to one person, after a review. A withheld text has its own reason
 * ({@link FeedbackStopReason}); these are for a review that left no text at all.
 *
 * <p>A reason never says more than its reader may know. A failure of Hephaestus never reads as a verdict on the work,
 * and nothing but a failure reads as one: a private cause is {@link #NO_FEEDBACK}.
 */
public enum SilenceReason {
    /** The review finished, and nothing new had to be said. It stands only on the record of a person. */
    NOTHING_TO_SAY,
    /** The review stopped before it could finish. */
    REVIEW_NOT_FINISHED,
    /** A newer review of the same work took over. */
    NEWER_REVIEW,
    /** The work changed before the review could use it. */
    WORK_CHANGED,
    /** The review records observations and gives no feedback. */
    OBSERVATIONS_ONLY,
    /** The review recorded observations, but no permitted model could write personal feedback. */
    MODEL_UNAVAILABLE,
    /** The review gives feedback only on the work, never to one person. */
    WORK_ONLY,
    /** The review gives feedback only to the person, because nothing is written on this kind of work. */
    PERSON_ONLY,
    /**
     * Hephaestus wrote no feedback, and this reason never says why: a setting keeps it back, the person already answered
     * the point, the result names no linked author, or a private cause, such as the choice or the erasure of a person. A
     * failure that the writer cannot tell from a private cause is here too. On the record of the work it also covers a
     * review that had nothing to say, see {@link #onWork}.
     */
    NO_FEEDBACK,
    /** Feedback of this kind is turned off for the work. It stands only on the record of a person. */
    NOT_ENABLED,
    /** No practice that was not met names a linked author. It stands only on the record of a person. */
    NO_LINKED_AUTHOR,
    /** The person could not get feedback when it was due. It stands only on that person's own record. */
    PERSON_NOT_ELIGIBLE,
    /** Hephaestus failed to write the feedback, or a rule refused its text. */
    NOT_WRITTEN;

    /**
     * This reason as the record of the work holds it. When feedback is due, a setting, a missing author and a private
     * cause arise only after a practice was not met. Beside "nothing to say", each would tell every reader of the work
     * that a result went against its author.
     */
    public SilenceReason onWork() {
        return switch (this) {
            case NOTHING_TO_SAY, NOT_ENABLED, NO_LINKED_AUTHOR, PERSON_NOT_ELIGIBLE, MODEL_UNAVAILABLE, NO_FEEDBACK ->
                NO_FEEDBACK;
            case REVIEW_NOT_FINISHED,
                    NEWER_REVIEW,
                    WORK_CHANGED,
                    OBSERVATIONS_ONLY,
                    WORK_ONLY,
                    PERSON_ONLY,
                    NOT_WRITTEN -> this;
        };
    }
}
