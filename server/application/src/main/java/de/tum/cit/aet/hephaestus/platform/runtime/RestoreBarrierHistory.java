package de.tum.cit.aet.hephaestus.platform.runtime;

import java.time.Instant;
import java.util.Optional;

/** Read port for the last hold of the restore barrier. */
public interface RestoreBarrierHistory {
    /**
     * When a restore, or an admin after it, last held the sends, also after that hold ended. What was stored before
     * this time can be older than what a provider has.
     */
    Optional<Instant> lastHeldSince();
}
