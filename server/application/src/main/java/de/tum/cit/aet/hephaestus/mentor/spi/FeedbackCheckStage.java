package de.tum.cit.aet.hephaestus.mentor.spi;

public enum FeedbackCheckStage {
    COMPOSITION,
    AUTOMATIC,
    /** History only: Approve first ended. Stored checks keep it, and nothing evaluates it. */
    APPROVED,
    EGRESS;
}
