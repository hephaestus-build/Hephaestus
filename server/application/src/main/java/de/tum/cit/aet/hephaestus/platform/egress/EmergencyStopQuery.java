package de.tum.cit.aet.hephaestus.platform.egress;

import java.time.Instant;
import java.util.Optional;

/**
 * Read port for the emergency stop of the instance. It is apart from silent mode: silent mode holds only sends back,
 * and reviews go on. The emergency stop also ends the running reviews, starts none and permits no model call. Each read
 * asks the database, as {@link SilentModeQuery} does.
 */
public interface EmergencyStopQuery {
    /**
     * What began up to this time does not go on: now while the stop is on, then the time when an admin ended it. Empty
     * if no admin ever stopped the instance.
     */
    Optional<Instant> endedUntil();

    boolean isStopped();
}
