package de.tum.cit.aet.hephaestus.reviews.spi;

/**
 * Why a result no longer says what holds for its work. A read computes it, so a correction, an erasure or a change of
 * the work shows on every page at once. When more than one is true, the first in this order is the answer.
 */
public enum NoLongerHolds {
    /** An admin marked the result incorrect. The mark can be removed. */
    MARKED_INCORRECT,
    /** The work is gone in its tool. */
    WORK_GONE,
    /**
     * A newer result of the same workflow says what holds for this work, practice and subject. It stays true when that
     * result is deleted.
     */
    NEWER_RESULT,
    /** The work changed after the result's review read it. */
    WORK_CHANGED
}
