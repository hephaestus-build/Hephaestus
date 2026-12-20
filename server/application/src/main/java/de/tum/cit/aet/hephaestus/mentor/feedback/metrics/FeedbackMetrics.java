package de.tum.cit.aet.hephaestus.mentor.feedback.metrics;

/** The names of the meters that feedback delivery records. */
public final class FeedbackMetrics {

    public static final String FEEDBACK_OLDEST_WAITING = "practice.feedback.oldest.waiting";
    public static final String FEEDBACK_SEND_ATTEMPTS = "practice.feedback.send.attempts";
    public static final String FEEDBACK_MARK_RESTORE_WAITING = "practice.feedback.mark.restore.waiting";
    public static final String FEEDBACK_SEND_READBACK_LIMIT = "practice.feedback.send.readback.limit";
    public static final String FEEDBACK_SETTLED = "practice.feedback.settled";
    public static final String REVIEW_FIRST_DELIVERY = "practice.review.first.delivery";
    public static final String FEEDBACK_READBACK = "practice.feedback.readback";
    public static final String CARD_COMMANDS = "practice.card.commands";
    public static final String FEEDBACK_THREAD_CHANGES = "practice.feedback.thread.changes";
    public static final String FEEDBACK_THREAD_ACTOR_MISMATCH = "practice.feedback.thread.actor.mismatch";

    private FeedbackMetrics() {}
}
