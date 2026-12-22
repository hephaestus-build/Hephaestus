package de.tum.cit.aet.hephaestus.connections.egress;

import org.springframework.modulith.NamedInterface;

/**
 * Read port for the restore barrier, consulted before Hephaestus writes to a provider. Reads hit the database uncached,
 * as Silent Mode's do: a cache would let a write through just after a restore raised the barrier.
 */
@NamedInterface(name = "provider", propagate = false)
public interface RestoreBarrierQuery {
    /** Whether a restore holds every send until each action that it left live is checked. */
    boolean isUp();
}
