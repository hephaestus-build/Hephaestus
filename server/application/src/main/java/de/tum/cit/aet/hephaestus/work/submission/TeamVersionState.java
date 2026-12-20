package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/**
 * Whether a submitted version still holds its content. A version leaves {@link #AVAILABLE} once and never returns, and
 * an ended version can only become {@link #ERASED}. The database enforces this for every writer.
 */
public enum TeamVersionState implements Lifecycle<TeamVersionState> {
    AVAILABLE,
    /** The team or item was removed, or a member withdrew it. */
    WITHDRAWN,
    EXPIRED,
    /**
     * Ended by an account erasure. An erasure now keeps the version and removes only its submitter (LF-BUILD-1 P3), so
     * no writer sets this state.
     */
    ERASED;

    @Override
    public boolean canTransitionTo(TeamVersionState next) {
        return next != this && next != AVAILABLE && (this == AVAILABLE || next == ERASED);
    }
}
