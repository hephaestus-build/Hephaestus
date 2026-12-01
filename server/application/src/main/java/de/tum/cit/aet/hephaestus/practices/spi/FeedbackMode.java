package de.tum.cit.aet.hephaestus.practices.spi;

public enum FeedbackMode {
    OFF,
    /**
     * Measured as Automatic, but its results stay with the person until they ask: never on the work, never in a message
     * that Hephaestus starts (ADR 0137). {@link FeedbackPlaces} says where its feedback may appear.
     */
    ON_REQUEST,
    APPROVE_FIRST,
    AUTOMATIC;
}
