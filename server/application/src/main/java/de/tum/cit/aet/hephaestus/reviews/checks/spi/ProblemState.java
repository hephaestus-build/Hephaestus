package de.tum.cit.aet.hephaestus.reviews.checks.spi;

/** Where a problem stands. It is computed from the problem's findings at each read and is never stored. */
public enum ProblemState {
    /** The newest check that looked for it saw it. */
    OPEN,
    /** A later revision no longer shows it. */
    REPAIRED,
    /** Another look at the same revision no longer shows it. */
    WITHDRAWN
}
