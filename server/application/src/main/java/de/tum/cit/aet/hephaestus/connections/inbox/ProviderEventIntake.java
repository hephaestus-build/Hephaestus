package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProviderEventIntake implements EventIntake {
    private final ProviderEventRepository events;
    private final ProviderEventStore queue;
    private final ObjectMapper mapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int store(Arrival arrival) {
        return queue.store(List.of(arrival));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> storeHandled(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        return events.storeHandled(row(arrival, mapper, null)).map(ProviderEventIntake::receipt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepPayload(long workspaceId, Receipt receipt, byte[] payload) {
        if (events.storeHandledPayload(workspaceId, receipt.id(), payload) != 1) {
            throw new IllegalStateException("Handled provider event " + receipt.id() + " is gone");
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> handledHeader(
            long workspaceId, IntegrationKind provider, Map<String, String> match, String name) {
        return events.handledHeader(workspaceId, stored(provider), mapper.writeValueAsString(match), name);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Receipt> enqueue(long workspaceId, Arrival arrival) {
        requireWorkspace(workspaceId, arrival);
        if (queue.store(List.of(arrival)) == 0) return Optional.empty();
        return events.findByWorkspaceIdAndProviderAndDeliveryKey(
                        workspaceId, stored(arrival.provider()), arrival.deliveryKey())
                .map(ProviderEventIntake::receipt);
    }

    @Override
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
                stored(arrival.provider()),
                arrival.subject(),
                handlerKey,
                ProviderEventStore.scopeKey(arrival.workspaceId(), arrival.subject()),
                arrival.deliveryKey(),
                mapper.writeValueAsString(arrival.headers()),
                arrival.payload());
    }

    /** The name of a provider in the row. */
    static String stored(IntegrationKind provider) {
        return provider.name().toLowerCase(Locale.ROOT);
    }
}
