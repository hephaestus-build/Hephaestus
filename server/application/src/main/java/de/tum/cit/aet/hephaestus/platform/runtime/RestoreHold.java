package de.tum.cit.aet.hephaestus.platform.runtime;

import java.time.Instant;
import java.util.Optional;

/** A restore holds new work until an instance admin confirms the checks. A failed read must abort the start. */
public interface RestoreHold {
    boolean isUp();

    /** Read under a shared lock that a new hold must wait for until the start transaction ends. */
    boolean heldForStart();

    /** Database time after the lock, or empty if recovery holds the review. */
    Optional<Instant> reviewStartTime();

    /** Do not send a new comment for work from before the last release. */
    boolean allowsSendFor(Instant cause);
}
