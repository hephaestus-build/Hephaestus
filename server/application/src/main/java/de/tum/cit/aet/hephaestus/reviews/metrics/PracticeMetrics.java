package de.tum.cit.aet.hephaestus.reviews.metrics;

import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class PracticeMetrics {

    /**
     * How long a review waited for the answer whether it may go on, by {@code form} ({@code plain}, or {@code held} for
     * a send or a start) and {@code answer} ({@code go}, {@code busy}, {@code wait}, {@code end}, {@code failed}).
     */
    public static final String REVIEW_PERMISSION = "agent.review.permission";

    /** Tries of the steps of review programs that ended, by {@code kind}, {@code status} and {@code reason}. */
    public static final String REVIEW_STEPS_ENDED = "practice.review.steps.ended";

    /** The open streams of running reviews on this server. */
    public static final String REVIEW_STREAMS = "practice.review.streams";

    /** The requests for such a stream, by {@code outcome} ({@code opened}, {@code refused} or {@code limited}). */
    public static final String REVIEW_STREAM_REQUESTS = "practice.review.stream.requests";

    /**
     * What a stream did after it opened, by {@code outcome} ({@code changed}, {@code send_failed}, {@code access_ended}
     * or {@code check_failed}).
     */
    public static final String REVIEW_STREAM_EVENTS = "practice.review.stream.events";

    /** The wakes of the streams through PostgreSQL, by {@code outcome} ({@code received} or {@code failed}). */
    public static final String REVIEW_STREAM_WAKES = "practice.review.stream.wakes";

    public static final String REVIEW_ENDED = "practice.review.ended";
    public static final String REVIEW_ITEMS_ENDED = "practice.review.items.ended";
    public static final String RESULT_SOURCE_GAPS = "practice.result.source.gaps";
    public static final String TRIAL_ENDED = "practice.trial.ended";
    public static final String FEEDBACK_RESPONSE = "practice.feedback.response";
    public static final String RESULT_RECORDED = "practice.result.recorded";
    public static final String RESULT_MARKED = "practice.result.marked";

    /** Reads behind {@code GET /user/work} that failed inside an answer that succeeded, by what could not be read. */
    public static final String WORK_LOOKUP_FAILURES = "practice.work.lookup.failures";

    /**
     * A recorded reason or code is a code constant, but no single enum holds them all. A value of any other shape
     * counts as {@code other}, so stored text never becomes a label.
     */
    private static final Pattern CONSTANT = Pattern.compile("[A-Za-z][A-Za-z_]{0,47}");

    private PracticeMetrics() {}

    /** The label of a recorded constant: the constant in lowercase, {@code none} without one, or {@code other}. */
    public static String constantLabel(@Nullable String recorded) {
        if (recorded == null) return "none";
        return CONSTANT.matcher(recorded).matches() ? recorded.toLowerCase(Locale.ROOT) : "other";
    }
}
