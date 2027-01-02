package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The sync of one thing that a connection reads: a repository, a channel, a collection, a file or a folder. The facts
 * stay in the tables of each integration.
 *
 * @param lastSyncedAt when a sync of it last succeeded, or null if none did
 * @param lastError why its last sync failed, or null if it did not
 */
public record SyncResourceState(
        State state,
        @Nullable Instant lastSyncedAt,
        @Nullable String lastError) {
    public enum State {
        ACTIVE,
        /** An admin has it in the list, and the connection does not read it now. */
        INACTIVE,
        /** Hephaestus could not start to read it. */
        FAILED,
    }
}
