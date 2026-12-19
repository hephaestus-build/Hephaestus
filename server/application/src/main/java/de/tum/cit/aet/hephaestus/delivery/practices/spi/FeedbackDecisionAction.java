package de.tum.cit.aet.hephaestus.delivery.practices.spi;

public enum FeedbackDecisionAction {
    /** History only: Approve first ended. Stored decisions keep it, and no request may record a new one. */
    APPROVE,
    /** History only: Approve first ended. Stored decisions keep it, and no request may record a new one. */
    REJECT,
    WITHDRAW,
    RESTORE;
}
