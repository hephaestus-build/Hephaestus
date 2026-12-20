package de.tum.cit.aet.hephaestus.reviews.practices.spi;

/** Why the dispatch holds a due measuring review for its model pool. */
public enum ReviewHoldReason {
    /** A started sandbox of a review in the pool has not claimed its run yet, so it keeps the pool's place. */
    STARTING,
    /** The pool takes one review in each dispatch pass; this one waits for its turn. */
    ADMITTED,
    /** The pool has no free session for another measurement. */
    FULL,
    /** The pool's calls are congested. */
    CONGESTED,
    /** The pool's newest measurement started within the admission spacing. */
    SPACING
}
