package de.tum.cit.aet.hephaestus.reviews.metrics;

import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class PracticeMetrics {

    /** Reviews that recorded a failure to write feedback. */
    public static final String REVIEW_FEEDBACK_FAILED = "practice.review.feedback.failed";

    public static final String AGENT_JOB_SERVER_ERROR = "agent.job.server.error";

    public static final String REVIEW_OCCASION_FAILURES = "practice.review.occasion.failures";
    public static final String REVIEW_RUN_AGE = "practice.review.run.age_seconds";
    public static final String REVIEW_WAKE_AGE = "practice.review.wake.age_seconds";
    /**
     * How long a review waited for the answer whether it may go on, by {@code form} ({@code plain}, or {@code held} for
     * a send or a start) and {@code answer} ({@code go}, {@code busy}, {@code wait}, {@code end}, {@code failed}).
     */
    public static final String REVIEW_PERMISSION = "agent.review.permission";

    /** Tries of the steps of review programs that ended, by {@code kind}, {@code status} and {@code reason}. */
    public static final String REVIEW_STEPS_ENDED = "practice.review.steps.ended";

    public static final String REVIEW_ENDED = "practice.review.ended";
    public static final String REVIEW_ITEMS_ENDED = "practice.review.items.ended";
    public static final String TRIAL_ENDED = "practice.trial.ended";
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
