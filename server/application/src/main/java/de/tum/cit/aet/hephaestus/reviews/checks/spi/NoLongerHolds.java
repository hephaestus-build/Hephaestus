package de.tum.cit.aet.hephaestus.reviews.checks.spi;

/**
 * Why a check no longer says what holds for its work. A read computes it, so a correction, an erasure or a change of
 * the work shows on every page at once. When more than one is true, the first in this order is the answer.
 */
public enum NoLongerHolds {
    /** An admin marked the check incorrect. The mark can be removed. */
    MARKED_INCORRECT,
    /** The work is gone in its tool. */
    WORK_GONE,
    /**
     * A newer check of the same workflow says what holds for this work, practice and subject. It stays true when that
     * check is deleted.
     */
    NEWER_CHECK,
    /** The work changed after the check's review read it. */
    WORK_CHANGED
}
