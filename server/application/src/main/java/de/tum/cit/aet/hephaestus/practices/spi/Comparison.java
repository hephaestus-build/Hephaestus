package de.tum.cit.aet.hephaestus.practices.spi;

public enum Comparison {
    COMPARABLE,
    FIRST_SCAN,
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
