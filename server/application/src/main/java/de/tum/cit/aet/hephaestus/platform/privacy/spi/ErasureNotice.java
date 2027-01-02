package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Tells a person that the erasure of their data ended. By then no row of theirs holds an address. */
public interface ErasureNotice {
    /** The address to keep until the erasure ends. Empty if this instance cannot tell the person now. */
    Optional<String> addressOf(long accountId);

    /** Runs in the transaction that completes the erasure and clears the address from its request. */
    void erasureEnded(Ended ended);

    /** @param copiesUnconfirmed whether an administrator did not confirm that every listed copy is gone */
    record Ended(UUID request, String address, Instant endedAt, boolean copiesUnconfirmed) {}
}
