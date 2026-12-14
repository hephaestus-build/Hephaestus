package de.tum.cit.aet.hephaestus.mentor.metrics;

/**
 * The closed list of the Mentor's counter series. Each constant is one series: a meter of {@link MentorMetrics}.
 * {@link MentorCounts} binds every constant, so each series reads 0 from start.
 */
public enum MentorCount {
    /** An answer effect whose committed answer text was missing at the proof. Any count is a defect. */
    ANSWER_TEXT_MISSING(Meter.ANSWER_TEXT_MISSING);

    /** The meters that the constants count on. {@link MentorCounts} maps each to its catalog name. */
    enum Meter {
        ANSWER_TEXT_MISSING
    }

    private final Meter meter;

    MentorCount(Meter meter) {
        this.meter = meter;
    }

    Meter meter() {
        return meter;
    }
}
