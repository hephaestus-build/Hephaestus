package de.tum.cit.aet.hephaestus.practices.spi;

public enum FeedbackCheckStage {
    COMPOSITION,
    AUTOMATIC,
    /** History only: Approve first ended. Stored checks keep it, and nothing evaluates it. */
    APPROVED,
    EGRESS;
}
