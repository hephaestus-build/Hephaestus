package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Duration;

/** The same deadline applies to a pending version and to the start that waits for it. */
public interface ItemEventTiming {
    Duration pendingRetryAfter();

    Duration pendingLapseAfter();

    int sweepBatchSize();

    Duration retainFor();

    /** Even if evidence expires sooner, a delivery must keep its deduplication key through its deadline. */
    default Duration historyFor() {
        return retainFor().compareTo(pendingLapseAfter()) < 0 ? pendingLapseAfter() : retainFor();
    }

    Duration quietWindowFor(ItemKind kind);

    Duration quietWindowCapFor(ItemKind kind);
}
