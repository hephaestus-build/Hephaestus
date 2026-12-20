package de.tum.cit.aet.hephaestus.work.integration.core.spi;

/** The result of checking whether the reviewed version is still the provider's head. */
public enum LiveHead {
    /** The provider's head is the reviewed version. */
    CURRENT,
    /** The provider's head moved past the reviewed version, whether or not this server has seen the push yet. */
    MOVED,
    /** The provider confirms the source branch of open work is missing. */
    SOURCE_BRANCH_MISSING,
    /**
     * The provider holds another item at the work's number: the reviewed item was deleted, and a new item took its
     * number. Nothing may be written there.
     */
    REPLACED,
    /** The provider's rate limit leaves too little budget for the check or the package. */
    RATE_LIMITED,
    /** The check could not establish the provider's head. */
    READ_FAILED
}
