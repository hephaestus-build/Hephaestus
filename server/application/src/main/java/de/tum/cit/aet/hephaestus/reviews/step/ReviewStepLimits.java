package de.tum.cit.aet.hephaestus.reviews.step;

/** The most that a review may store of its steps. {@code review-steps.ts} knows the first five. */
final class ReviewStepLimits {
    static final int NAME = 64;
    static final int PATH = 512;
    static final int LOOP_KEY = 4096;
    static final int DEPENDENCIES = 200;
    static final int OUTPUT_BYTES = 131_072;
    static final int ERROR = 500;
    static final int TRIES = 20;

    /** For one copy of the work. Calls that run at the same time can each pass the limits of a job once. */
    static final int JOB_ROWS = 1000;

    static final long JOB_BYTES = 16L * 1024 * 1024;

    private ReviewStepLimits() {}
}
