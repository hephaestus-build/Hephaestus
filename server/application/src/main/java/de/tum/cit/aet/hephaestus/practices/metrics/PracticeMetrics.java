package de.tum.cit.aet.hephaestus.practices.metrics;

public final class PracticeMetrics {

    public static final String COPY_GUARDRAIL_CHECKS = "practice.copy.guardrail.checks";
    public static final String FEEDBACK_OLDEST_WAITING = "practice.feedback.oldest.waiting";
    public static final String FEEDBACK_SEND_ATTEMPTS = "practice.feedback.send.attempts";
    public static final String FEEDBACK_MARK_RESTORE_WAITING = "practice.feedback.mark.restore.waiting";
    public static final String FEEDBACK_SEND_READBACK_LIMIT = "practice.feedback.send.readback.limit";
    public static final String FEEDBACK_SETTLED = "practice.feedback.settled";
    public static final String REVIEW_FIRST_DELIVERY = "practice.review.first.delivery";
    public static final String REVIEW_ENDED = "practice.review.ended";
    public static final String REVIEW_ITEMS_ENDED = "practice.review.items.ended";
    public static final String TRIAL_ENDED = "practice.trial.ended";
    public static final String FEEDBACK_READBACK = "practice.feedback.readback";
    public static final String CARD_COMMANDS = "practice.card.commands";
    public static final String FEEDBACK_RESPONSE = "practice.feedback.response";
    public static final String FEEDBACK_THREAD_CHANGES = "practice.feedback.thread.changes";
    public static final String FEEDBACK_THREAD_ACTOR_MISMATCH = "practice.feedback.thread.actor.mismatch";
    public static final String RESULT_RECORDED = "practice.result.recorded";
    public static final String RESULT_MARKED = "practice.result.marked";
    public static final String USAGE_RELEASE_RUNS = "practice.usage.release.runs";
    public static final String USAGE_RELEASES = "practice.usage.releases";

    /** Reads behind {@code GET /user/work} that failed inside an answer that succeeded, by what could not be read. */
    public static final String WORK_LOOKUP_FAILURES = "practice.work.lookup.failures";

    private PracticeMetrics() {}
}
