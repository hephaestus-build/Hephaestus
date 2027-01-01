package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics;

/** The names of the meters of feedback delivery, responses to it, and questions on the work. */
public final class FeedbackMetrics {

    public static final String FEEDBACK_RESPONSE = "practice.feedback.response";
    public static final String FEEDBACK_OLDEST_WAITING = "practice.feedback.oldest.waiting";
    public static final String FEEDBACK_SEND_ATTEMPTS = "practice.feedback.send.attempts";
    public static final String FEEDBACK_SEND_READBACK_LIMIT = "practice.feedback.send.readback.limit";
    public static final String FEEDBACK_SETTLED = "practice.feedback.settled";
    public static final String REVIEW_FIRST_DELIVERY = "practice.review.first.delivery";
    public static final String FEEDBACK_READBACK = "practice.feedback.readback";

    public static final String QUESTION_ENDED = "mentoring.question.ended";
    public static final String QUESTION_FIRST_ANSWER = "mentoring.question.first.answer";
    public static final String QUESTION_OLDEST_OPEN = "mentoring.question.oldest.open_seconds";

    private FeedbackMetrics() {}
}
