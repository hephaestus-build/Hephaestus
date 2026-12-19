package de.tum.cit.aet.hephaestus.mentor.practices.spi;

/** Why the mentor retired an advice entry. */
public enum AdviceRetireReason {
    /** Later work meets the practice. */
    RESOLVED,
    /** The practice or the work changed, so the advice no longer applies. */
    NO_LONGER_APPLIES
}
