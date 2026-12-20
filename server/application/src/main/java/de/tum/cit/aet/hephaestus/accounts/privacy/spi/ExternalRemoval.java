package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One copy outside Hephaestus that a store removes before its erasure step, and how its removal stands. Ids and codes
 * only. The erasure records it on the request, waits while it is pending, and lists it for the administrator when the
 * removal ends without removing it.
 *
 * @param removalId stable for the copy: the erasure keys its record by it, because the locator can change while the
 *     copy is in flight
 * @param locator the copy's provider locator as an administrator finds it, ids only
 * @param actionId the outbox action that removes it, while one may still run
 * @param enqueuedAt when the removal was enqueued, on the database clock: the erasure's wait bound counts from it
 */
public record ExternalRemoval(
        UUID removalId,
        long workspaceId,
        String locator,
        @Nullable UUID actionId,
        Instant enqueuedAt,
        State state) {

    /** How the removal stands. Every state but {@link #PENDING} is terminal for the removal. */
    public enum State {
        /** The removal may still run. */
        PENDING,
        DELETED,
        ALREADY_GONE,
        /** The removal ended, and the copy may still be there. */
        NOT_CONFIRMED_GONE,
        NOT_DELETABLE,
        /** No connection could run the removal. */
        NOT_CONFIGURED;

        public boolean removed() {
            return this == DELETED || this == ALREADY_GONE;
        }
    }
}
