package de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry;

/**
 * The closed list of records that the mentoring modules write. A record's name and message are literals here, so no
 * text of a person can become either. A producer adds its events to this enum, where review sees the list as a whole.
 */
public enum MentoringLogEvent {
    OPERATION_FAILED("mentoring.operation.failed", "A mentoring operation failed"),
    PERSONAL_TURN_DECIDED("mentoring.personal_turn.decided", "A personal turn ended"),
    PERSONAL_TURN_FAILED("mentoring.personal_turn.failed", "A personal turn failed"),
    PERSONAL_TURN_LIMITED("mentoring.personal_turn.limited", "A personal turn used all its steps"),
    SHARED_TURN_DECIDED("mentoring.work_turn.decided", "A turn of a shared session ended"),
    SHARED_TURN_FAILED("mentoring.work_turn.failed", "A turn of a shared session failed"),
    SHARED_TURN_LIMITED("mentoring.work_turn.limited", "A turn of a shared session used all its steps"),
    RECHECK_STOPPED(
            "mentoring.recheck.stopped", "Stopped the recheck because the item or question is no longer available"),
    CONTEXT_FENCE_HELD(
            "mentoring.context_fence.held", "Held the conversation context fence for longer than its target"),
    READINESS_UNKNOWN("mentoring.readiness.unknown", "Could not resolve whether conversations are ready"),
    BOARD_FEEDBACK_OVERDUE(
            "mentoring.board_feedback.overdue", "Board feedback ended without a decision of the shared session");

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
