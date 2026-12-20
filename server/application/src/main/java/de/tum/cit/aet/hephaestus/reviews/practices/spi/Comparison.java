package de.tum.cit.aet.hephaestus.reviews.practices.spi;

public enum Comparison {
    COMPARABLE,
    FIRST_SCAN,
    /**
     * The review is closed, read a submitted version that is still available, and has no earlier closed review of the
     * same item, setup and team.
     */
    FIRST_REVIEW,
    METHOD_CHANGED,
    STANDARD_CHANGED,
    INCOMPLETE,
    MIXED,
    /**
     * The two reviews cannot be compared at all: the version that one of them read is no longer available, or the
     * reader may not read one of them (REVIEWS-CONTRACT W6, ADR 0167 decision 3). No problem reads as new, unchanged,
     * updated or absent.
     */
    NOT_COMPARABLE;
}
