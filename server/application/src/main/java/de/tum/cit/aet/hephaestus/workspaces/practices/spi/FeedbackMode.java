package de.tum.cit.aet.hephaestus.workspaces.practices.spi;

public enum FeedbackMode {
    OFF,
    /**
     * Measured as Automatic, but its results stay with the person until they ask: never on the work, never in a message
     * that Hephaestus starts (ADR 0137). {@link FeedbackPlaces} says where its feedback may appear.
     */
    ON_REQUEST,
    /**
     * History only. Approve first ended at the cutover (ADR 0121, update of 2026-12-09, C8), and no write or read
     * offers it. A sealed result, an audit row or a practice version from before the cutover can still name it, and it
     * places and counts as {@link #AUTOMATIC} ({@link FeedbackPlaces}).
     */
    APPROVE_FIRST,
    AUTOMATIC;
}
