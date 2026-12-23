package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Stores a verified delivery for a module that decides about it in the transaction of the receiver. */
@NamedInterface(name = "inbox", propagate = false)
public interface EventIntake {
    /**
     * A delivery for one workspace, or for the installation when {@code workspaceId} is null.
     *
     * @param endsAccess whether a paused workspace still handles it, as {@link VerifiedEvent#endsAccess()} says
     */
    @SuppressWarnings("ArrayRecordComponent") // Written once into the row; no caller compares arrivals.
    @NamedInterface(name = "inbox", propagate = false)
    record Arrival(
            @Nullable Long workspaceId,
            IntegrationKind provider,
            String subject,
            String deliveryKey,
            boolean endsAccess,
            Map<String, String> headers,
            byte[] payload) {
        /** The same delivery with other content. */
        public Arrival with(Map<String, String> changedHeaders, byte[] changedPayload) {
            return new Arrival(workspaceId, provider, subject, deliveryKey, endsAccess, changedHeaders, changedPayload);
        }
    }

    /** The stored row of one delivery. */
    @NamedInterface(name = "inbox", propagate = false)
    record Receipt(long id, Instant receivedAt) {}

    /** Queues a delivery for its handler. Returns the number of new rows, so 0 when it was stored before. */
    int store(Arrival arrival);

    /**
     * Queues a delivery, as {@link #store}, for a caller that also keeps a reference to its row. Empty when the delivery
     * was stored before.
     */
    Optional<Receipt> enqueue(long workspaceId, Arrival arrival);

    /**
     * Stores a delivery that the caller handles inside its receive transaction, so the queue never claims it. Empty when
     * the delivery was stored before.
     */
    Optional<Receipt> storeHandled(long workspaceId, Arrival arrival);

    /**
     * Keeps the payload of a delivery that {@link #storeHandled} stored without one, for a caller that decided only
     * after its admission that the row may hold the content.
     */
    void keepPayload(long workspaceId, Receipt receipt, byte[] payload);

    /**
     * A header of the handled row of the workspace and provider whose headers hold all of {@code match}, such as the
     * author that the row recorded for a message.
     */
    Optional<String> handledHeader(long workspaceId, IntegrationKind provider, Map<String, String> match, String name);

    /** Limits how long each later statement of the caller's transaction waits for a lock. */
    void boundLocks(Duration timeout);
}
