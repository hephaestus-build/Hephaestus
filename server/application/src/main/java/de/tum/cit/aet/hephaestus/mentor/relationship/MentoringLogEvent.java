package de.tum.cit.aet.hephaestus.mentor.relationship;

/**
 * The closed list of records that the mentoring modules write. A record's name and message are literals here, so no
 * text of a person can become either. A producer adds its events to this enum, where review sees the list as a whole.
 */
public enum MentoringLogEvent {
    REVIEW_EVENT_TAKEN("mentoring.review.event.taken", "Mentor review event taken"),
    REVIEW_REQUEST_ENDED("mentoring.review.request.ended", "Mentor review request ended"),
    REVIEW_WAITING_READ_FAILED(
            "mentoring.review.waiting.read.failed", "Mentor review waiting read failed, keeping the last value"),
    QUESTIONS_LIST_FAILED(
            "mentoring.question.list.failed",
            "The mentor could not list the waiting questions outside a workspace; the next tick tries again"),
    QUESTION_RUN_FAILED(
            "mentoring.question.run.failed",
            "A question outside a workspace failed; its lease lapses and a later claim tries it again"),
    OPERATION_FAILED("mentoring.operation.failed", "A mentoring operation failed");

    private final String eventName;
    private final String message;

    MentoringLogEvent(String eventName, String message) {
        this.eventName = eventName;
        this.message = message;
    }

    /** The {@code event.name} of the record, such as {@code mentoring.turn.ended}. */
    public final String eventName() {
        return eventName;
    }

    /** The record's fixed message, for a person who reads the log. */
    public final String message() {
        return message;
    }
}
