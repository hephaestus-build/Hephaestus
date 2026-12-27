package de.tum.cit.aet.hephaestus.mentor.spi;

public enum ConversationDecision {
    ADMIT,
    FEEDBACK_OFF,
    CONVERSATION_UNAVAILABLE,
    GATE_REFUSED,
    UNATTRIBUTABLE_SUBJECT,
    /** Earlier admission responses can carry this decision. */
    REVIEWER_DEFERRED,
    BACKFILL_QUIET
}
