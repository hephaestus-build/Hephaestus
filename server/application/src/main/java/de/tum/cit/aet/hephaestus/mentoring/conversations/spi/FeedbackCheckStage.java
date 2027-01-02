package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

public enum FeedbackCheckStage {
    COMPOSITION,
    AUTOMATIC,
    /**
     * History only: Approve first ended, and no new check has this stage. It stays because the review timing leaves out
     * feedback whose stored checks have it: an admin's approval decided when that feedback was posted. A stored entry
     * can have an empty list of checks.
     */
    APPROVED,
    EGRESS;
}
