package de.tum.cit.aet.hephaestus.mentoring.relationship;

/**
 * The closed list of records that the mentoring modules write. A record's name and message are literals here, so no
 * text of a person can become either. A producer adds its events to this enum, where review sees the list as a whole.
 */
public enum MentoringLogEvent {
    OPERATION_FAILED("mentoring.operation.failed", "A mentoring operation failed"),
    MENTOR_TURN_DECIDED("mentoring.mentor_turn.decided", "A turn of a Mentor ended"),
    MENTOR_TURN_FAILED("mentoring.mentor_turn.failed", "A turn of a Mentor failed"),
    MENTOR_TURN_LIMITED("mentoring.mentor_turn.limited", "A turn of a Mentor used all its steps"),
    WORK_TURN_DECIDED("mentoring.work_turn.decided", "A turn of a work session ended"),
    WORK_TURN_FAILED("mentoring.work_turn.failed", "A turn of a work session failed"),
    WORK_TURN_LIMITED("mentoring.work_turn.limited", "A turn of a work session used all its steps"),
    BOARD_FEEDBACK_OVERDUE(
            "mentoring.board_feedback.overdue", "Board feedback ended without a decision of the work session");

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
