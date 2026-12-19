package de.tum.cit.aet.hephaestus.agentruns.practices.spi;

/**
 * The number of a review attempt against the claim epoch of its run. A review numbers its attempts from 0, as its
 * stored results and evidence do; its run numbers its claims from 1. This is the one conversion
 * between the two in Java; {@code ReviewRunKind.ATTEMPT_OF_RUN} reads the same number in SQL.
 */
public final class ReviewAttemptNumber {
    private ReviewAttemptNumber() {}

    /** The review attempt that the claim numbered {@code epoch} runs. */
    public static int ofEpoch(int epoch) {
        return epoch - 1;
    }

    /** The claim epoch of a review attempt. */
    public static int toEpoch(int attempt) {
        return attempt + 1;
    }
}
