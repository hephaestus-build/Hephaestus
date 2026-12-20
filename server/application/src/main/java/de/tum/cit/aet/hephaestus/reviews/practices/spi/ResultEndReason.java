package de.tum.cit.aet.hephaestus.reviews.practices.spi;

public enum ResultEndReason {
    REPLACED,
    OUTRANKED,
    WORK_CHANGED,
    REPAIRED,
    REMOVED,
    /** The review setup whose lineage held the result was deleted. */
    SETUP_REMOVED;
}
