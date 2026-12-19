package de.tum.cit.aet.hephaestus.reviews.practices.metrics;

import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class PracticeMetrics {

    public static final String FEEDBACK_OLDEST_WAITING = "practice.feedback.oldest.waiting";
    public static final String FEEDBACK_SEND_ATTEMPTS = "practice.feedback.send.attempts";
    public static final String FEEDBACK_MARK_RESTORE_WAITING = "practice.feedback.mark.restore.waiting";
    public static final String FEEDBACK_SEND_READBACK_LIMIT = "practice.feedback.send.readback.limit";
    public static final String FEEDBACK_SETTLED = "practice.feedback.settled";
    public static final String REVIEW_FIRST_DELIVERY = "practice.review.first.delivery";
    public static final String REVIEW_ENDED = "practice.review.ended";
    public static final String REVIEW_ITEMS_ENDED = "practice.review.items.ended";
    public static final String RESULT_SOURCE_GAPS = "practice.result.source.gaps";
    public static final String TRIAL_ENDED = "practice.trial.ended";
    public static final String FEEDBACK_READBACK = "practice.feedback.readback";
    public static final String CARD_COMMANDS = "practice.card.commands";
    public static final String FEEDBACK_RESPONSE = "practice.feedback.response";
    public static final String FEEDBACK_THREAD_CHANGES = "practice.feedback.thread.changes";
    public static final String FEEDBACK_THREAD_ACTOR_MISMATCH = "practice.feedback.thread.actor.mismatch";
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
