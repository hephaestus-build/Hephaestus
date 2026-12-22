package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Arrival;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Provider-specific admissions join the verified receiver's transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "api", propagate = false)
public class ProviderEventIntake {
    private final ProviderEventRepository events;
    private final ProviderEventStore queue;
    private final ObjectMapper mapper;

    /** The stored row of one delivery. */
    @NamedInterface(name = "api", propagate = false)
    public record Receipt(long id, Instant receivedAt) {}

    /**
     * Stores a delivery that the caller handles inside its receive transaction, so the queue never claims it. Empty when
     * the delivery was stored before.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> storeHandled(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        return events.storeHandled(row(arrival, mapper, null)).map(ProviderEventIntake::receipt);
    }

    /**
     * Keeps the payload of a delivery that {@link #storeHandled} stored without one, for a caller that decided only
     * after its admission that the row may hold the content.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepPayload(long workspaceId, Receipt receipt, byte[] payload) {
        if (events.storeHandledPayload(workspaceId, receipt.id(), payload) != 1) {
            throw new IllegalStateException("Handled provider event " + receipt.id() + " is gone");
        }
    }

    /**
     * A header of the handled row of the workspace and provider whose headers hold all of {@code match}, such as the
     * author that the row recorded for a message.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> handledHeader(long workspaceId, String provider, Map<String, String> match, String name) {
        return events.handledHeader(workspaceId, provider, mapper.writeValueAsString(match), name);
    }

    /**
     * Queues a delivery, as {@link ProviderEventStore#store}, for a caller that also keeps a reference to its row. Empty
     * when the delivery was stored before.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> enqueue(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        if (queue.store(List.of(arrival)) == 0) return Optional.empty();
        return events.findByWorkspaceIdAndProviderAndDeliveryKey(workspaceId, arrival.provider(), arrival.deliveryKey())
                .map(ProviderEventIntake::receipt);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void boundLocks(Duration timeout) {
        events.boundLocks(timeout.toMillis() + "ms");
    }

    private static void requireWorkspace(long workspaceId, Arrival arrival) {
        if (!Long.valueOf(workspaceId).equals(arrival.workspaceId()))
            throw new IllegalArgumentException("Arrival must match the verified workspace");
    }

    private static Receipt receipt(ProviderEventRepository.ReceiptRow row) {
        return new Receipt(row.getId(), row.getReceivedAt());
    }

    static ProviderEventRepository.NewEvent row(Arrival arrival, ObjectMapper mapper, @Nullable String handlerKey) {
        return new ProviderEventRepository.NewEvent(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                handlerKey,
                ProviderEventStore.scopeKey(arrival.workspaceId(), arrival.subject()),
                arrival.deliveryKey(),
                mapper.writeValueAsString(arrival.headers()),
                arrival.payload());
    }
}
