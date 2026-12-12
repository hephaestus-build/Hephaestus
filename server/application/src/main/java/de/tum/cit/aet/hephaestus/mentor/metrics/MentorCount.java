package de.tum.cit.aet.hephaestus.mentor.metrics;

import org.jspecify.annotations.Nullable;

/**
 * The closed list of the Mentor's counter series. Each constant is one series: a meter of {@link MentorMetrics} and,
 * where the meter has several series, a fixed label value. {@link MentorCounts} binds every constant, so each series
 * reads 0 from start.
 */
public enum MentorCount {
    /** An answer effect whose committed answer text was missing at the proof. Any count is a defect. */
    ANSWER_TEXT_MISSING(Meter.ANSWER_TEXT_MISSING, null, null),
    /** An account's or a team's review attempt, or a listing of them, failed and is tried again. */
    REVIEW_RUN_FAILED(Meter.REVIEW_PASS_FAILURES, "step", "run");

    /** The meters that the constants count on. {@link MentorCounts} maps each to its catalog name. */
    enum Meter {
        ANSWER_TEXT_MISSING,
        REVIEW_PASS_FAILURES
    }

    private final Meter meter;
    private final @Nullable String label;
    private final @Nullable String value;

    MentorCount(Meter meter, @Nullable String label, @Nullable String value) {
        this.meter = meter;
        this.label = label;
        this.value = value;
    }

    Meter meter() {
        return meter;
    }

    @Nullable
    String label() {
        return label;
    }

    @Nullable
    String value() {
        return value;
    }
}
