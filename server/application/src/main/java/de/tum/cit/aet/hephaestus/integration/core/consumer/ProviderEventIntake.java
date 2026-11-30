package de.tum.cit.aet.hephaestus.integration.core.consumer;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore.Arrival;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Provider-specific admissions join the verified receiver's transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ProviderEventIntake {
    private final ProviderEventRepository events;
    private final ProviderEventStore queue;
    private final ObjectMapper mapper;

    /** The stored row of one delivery. */
    public record Receipt(long id, Instant receivedAt) {}

    /**
     * Stores a delivery that the caller handles inside its receive transaction, so the queue never claims it. Empty when
     * the delivery was stored before.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> storeHandled(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        return events.storeHandled(row(arrival, mapper)).map(ProviderEventIntake::receipt);
    }

    /**
     * Queues a delivery, as {@link ProviderEventStore#store}, for a caller that also keeps a reference to its row. Empty
     * when the delivery was stored before.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> enqueue(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        if (queue.store(List.of(arrival)) == 0) return Optional.empty();
        return events.findByWorkspaceIdAndProviderAndDeliveryKey(
                        workspaceId, arrival.provider(), arrival.deliveryKey())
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

    static ProviderEventRepository.NewEvent row(Arrival arrival, ObjectMapper mapper) {
        return new ProviderEventRepository.NewEvent(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                ProviderEventStore.scopeKey(arrival.workspaceId(), arrival.subject()),
                arrival.deliveryKey(),
                mapper.writeValueAsString(arrival.headers()),
                arrival.payload());
    }
}
