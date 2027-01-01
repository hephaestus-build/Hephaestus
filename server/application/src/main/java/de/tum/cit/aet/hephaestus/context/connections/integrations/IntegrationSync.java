package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import org.springframework.modulith.NamedInterface;

@FunctionalInterface
@NamedInterface(name = "spi", propagate = false)
public interface IntegrationSync<T, P> {
    void sync(SyncRun<T, P> run);

    /** Cron for a full read, or "-" when there is no scheduled read. */
    default String schedule() {
        return "-";
    }

    /** The scheduler checks this before it creates a waiting pass. No provider calls here. */
    default boolean sourcesWait(Receiver receiver) {
        return false;
    }

    default boolean supportsBackfill() {
        return false;
    }

    default boolean initialOnResume() {
        return false;
    }

    /** Resolve a declared family only when the sync traverses its listings. */
    default SyncRun.Coverage<T, P> coverage(Receiver receiver, String family) {
        throw new IllegalArgumentException("Unknown sync family: " + family);
    }
}
