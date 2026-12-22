package de.tum.cit.aet.hephaestus.connections.egress;

import java.time.Instant;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Read port for the last hold of the restore barrier. */
@NamedInterface(name = "provider", propagate = false)
public interface RestoreBarrierHistory {
    /**
     * When a restore, or an admin after it, last held the sends, also after that hold ended. What was stored before
     * this time can be older than what a provider has.
     */
    Optional<Instant> lastHeldSince();
}
