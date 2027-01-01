package de.tum.cit.aet.hephaestus.platform.egress;

import java.time.Instant;

/**
 * Read port for the instance-wide silent mode, consulted before Hephaestus posts content
 * outward. Reads hit the singleton row uncached: a cache would keep sending just after an engage,
 * which is the one direction an emergency brake must never be stale in.
 *
 * <p>Suppresses outbound delivery only. Reviews still run and record their results while engaged,
 * and held-back feedback is never posted retroactively on release.
 */
public interface SilentModeQuery {
    boolean isSilentModeEngaged();

    /**
     * Whether a new text may go out for something that happened at {@code cause}. What silent mode held back is not sent
     * later, and a new text for a cause from before its end can repeat it.
     */
    default boolean allowsSendFor(Instant cause) {
        return !isSilentModeEngaged();
    }
}
