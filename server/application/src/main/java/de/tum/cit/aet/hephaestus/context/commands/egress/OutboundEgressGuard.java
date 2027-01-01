package de.tum.cit.aet.hephaestus.context.commands.egress;

import org.springframework.modulith.NamedInterface;

/**
 * Final, fail-closed check immediately before an external delivery-write attempt. Silent Mode and the restore barrier
 * each refuse it; a read, such as a readback or a restore check, never asks.
 */
@NamedInterface(name = "spi", propagate = false)
public interface OutboundEgressGuard {
    /** Throws {@link OutboundEgressSuppressedException} when the write may not go out now, or when nobody can tell. */
    void requireDeliveryAllowed(String operation);

    /** The same decision, for a write that waits instead of failing. */
    boolean deliveryAllowed(String operation);
}
