package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import org.jspecify.annotations.Nullable;

/**
 * How one tested version answers one expectation, beside the version in use. One test of each version counts: the
 * newest. Nothing votes.
 */
public enum TestReading {
    NOW_RIGHT,
    NOW_WRONG,
    STILL_RIGHT,
    STILL_WRONG,
    /** No version is in use, so there is nothing to compare with. */
    RIGHT,
    WRONG,
    NO_EXPECTED_ANSWER,
    /** A test did not run to its end, or it left evidence out. */
    INCOMPLETE;

    /**
     * @param inUse whether the workflow has a version in use
     * @param before the outcome of the version in use, absent without a complete test of it
     * @param after the outcome of the tested version, absent without a complete test of it
     */
    static TestReading of(@Nullable String expected, boolean inUse, @Nullable String before, @Nullable String after) {
        if (expected == null) return NO_EXPECTED_ANSWER;
        if (after == null || (inUse && before == null)) return INCOMPLETE;
        boolean right = expected.equals(after);
        if (!inUse) return right ? RIGHT : WRONG;
        if (expected.equals(before)) return right ? STILL_RIGHT : NOW_WRONG;
        return right ? NOW_RIGHT : STILL_WRONG;
    }
}
