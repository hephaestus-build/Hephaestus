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
    /** An account's or a board's review attempt, or a listing of them, failed and is tried again. */
    REVIEW_RUN_FAILED(Meter.REVIEW_PASS_FAILURES, "step", "run"),
    // What became of a board post that its commit answered: the read's silences, and the call's two ends.
    BOARD_POST_WRITTEN(Meter.BOARD_POST, "outcome", "WRITTEN"),
    BOARD_POST_ANSWER_INVALID(Meter.BOARD_POST, "outcome", "ANSWER_INVALID"),
    BOARD_POST_NOTHING_TO_SAY(Meter.BOARD_POST, "outcome", "NOTHING_TO_SAY"),
    BOARD_POST_NOT_ENABLED(Meter.BOARD_POST, "outcome", "NOT_ENABLED"),
    BOARD_POST_TOO_LARGE(Meter.BOARD_POST, "outcome", "TOO_LARGE"),
    BOARD_POST_OUTPUT_LIMIT(Meter.BOARD_POST, "outcome", "OUTPUT_LIMIT"),
    // Why the check refused a board review reply.
    BOARD_REPLY_REFUSED_MALFORMED(Meter.BOARD_REPLY_REFUSED, "reason", "MALFORMED"),
    BOARD_REPLY_REFUSED_NO_CITATION(Meter.BOARD_REPLY_REFUSED, "reason", "NO_CITATION"),
    BOARD_REPLY_REFUSED_UNKNOWN_CITATION(Meter.BOARD_REPLY_REFUSED, "reason", "UNKNOWN_CITATION"),
    BOARD_REPLY_REFUSED_GRADE_WORD(Meter.BOARD_REPLY_REFUSED, "reason", "GRADE_WORD"),
    BOARD_REPLY_REFUSED_NO_CALL(Meter.BOARD_REPLY_REFUSED, "reason", "NO_CALL"),
    // A review call that the model gateway refused, for any owner, by what the attempt ended with.
    REVIEW_CALL_REFUSED_PASSING(Meter.REVIEW_CALL_REFUSED, "refusal", "passing"),
    REVIEW_CALL_REFUSED_CONSENT_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "consent_changed"),
    REVIEW_CALL_REFUSED_AUTHORIZATION_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "authorization_changed"),
    REVIEW_CALL_REFUSED_REVIEW_UNAVAILABLE(Meter.REVIEW_CALL_REFUSED, "refusal", "review_unavailable"),
    REVIEW_CALL_REFUSED_NOT_ADMITTED(Meter.REVIEW_CALL_REFUSED, "refusal", "not_admitted"),
    REVIEW_CALL_REFUSED_LIMITS_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "limits_changed"),
    REVIEW_CALL_REFUSED_STALE_ATTEMPT(Meter.REVIEW_CALL_REFUSED, "refusal", "stale_attempt"),
    REVIEW_CALL_REFUSED_PROVIDER_REFUSED(Meter.REVIEW_CALL_REFUSED, "refusal", "provider_refused"),
    // A model call that failed because the AI provider was unavailable, by whose mentor made it.
    PROVIDER_UNAVAILABLE_BOARD(Meter.PROVIDER_UNAVAILABLE, "owner", "board");

    /** The meters that the constants count on. {@link MentorCounts} maps each to its catalog name. */
    enum Meter {
        ANSWER_TEXT_MISSING,
        REVIEW_PASS_FAILURES,
        BOARD_POST,
        BOARD_REPLY_REFUSED,
        REVIEW_CALL_REFUSED,
        PROVIDER_UNAVAILABLE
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
