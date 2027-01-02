package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Duration;

/** The same deadline applies to a pending version and to the start that waits for it. */
public interface ItemEventTiming {
    Duration pendingRetryAfter();

    Duration pendingLapseAfter();

    int sweepBatchSize();

    Duration retainFor();

    /** Keep each delivery key until the deadline for resolving the version. */
    default Duration historyFor() {
        return retainFor().compareTo(pendingLapseAfter()) < 0 ? pendingLapseAfter() : retainFor();
    }

    Duration quietWindowFor(ItemKind kind);

    Duration quietWindowCapFor(ItemKind kind);
}
