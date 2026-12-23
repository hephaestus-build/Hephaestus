package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventAdmission.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Stores a verified event that an admission decides about in the transaction of the receiver. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class InboxArrivals {
    /**
     * A delivery for one workspace, or for the installation when {@code workspaceId} is null.
     *
     * @param onlyRemoves as {@link VerifiedEvent#onlyRemoves()} says. Such an event does not wait for the others of its scope.
     */
    @SuppressWarnings("ArrayRecordComponent") // Written once into the row; no caller compares arrivals.
    public record Arrival(
            @Nullable Long workspaceId,
            IntegrationKind provider,
            String subject,
            String deliveryKey,
            boolean onlyRemoves,
            Map<String, String> headers,
            byte[] payload) {}

    private final ProviderEventRepository events;
    private final ProviderEventStore queue;
    private final ProviderEventNotifications notifications;
    private final ProviderEventSubjects subjects;
    private final ObjectMapper mapper;

    /**
     * Asks the admission about an event that the inbox does not hold yet, and does what it answers.
     *
     * @return whether the inbox holds one more row
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> boolean receive(long connectionId, Arrival arrival, ProviderEventAdmission<T> admission) {
        long workspaceId = Objects.requireNonNull(arrival.workspaceId());
        events.boundLocks(admission.lockWait().toMillis() + "ms");
        // The row comes first, so a repeated delivery asks nobody. It gets the content only when the answer allows it.
        var stored = events.storeHandled(queue.row(withoutContent(arrival), null));
        if (stored.isEmpty()) return false;
        long id = stored.get().getId();
        Answer answer = admission.receive(
                mapper.readValue(arrival.payload(), admission.payloadType()),
                new Received(
                        workspaceId,
                        connectionId,
                        id,
                        stored.get().getReceivedAt(),
                        (match, name) -> events.handledHeader(
                                workspaceId, arrival.provider().path(), mapper.writeValueAsString(match), name)));
        int changed = switch (answer) {
            case Answer.StoreNothing() -> events.deleteHandled(workspaceId, id);
            case Answer.Handled(var headers, var keepsContent) ->
                events.keepHandled(
                        workspaceId,
                        id,
                        mapper.writeValueAsString(joined(arrival.headers(), headers)),
                        keepsContent ? arrival.payload() : noContent());
            case Answer.Later(var reduced) ->
                enqueue(
                        workspaceId,
                        id,
                        arrival.subject(),
                        reduced == null ? arrival.payload() : mapper.writeValueAsBytes(reduced));
        };
        if (changed != 1) throw new IllegalStateException("The row " + id + " of an arriving event is gone");
        return !(answer instanceof Answer.StoreNothing);
    }

    private int enqueue(long workspaceId, long id, String subject, byte[] payload) {
        String handler = subjects.parse(subject).map(EventTypeKey::handlerKey).orElse(null);
        int queued = events.enqueueHandled(workspaceId, id, handler, payload);
        if (queued > 0) notifications.queuedAfterCommit();
        return queued;
    }

    private record Received(
            long workspaceId,
            long connectionId,
            long rowId,
            Instant receivedAt,
            BiFunction<Map<String, String>, String, Optional<String>> earlier)
            implements EventArrival {
        @Override
        public Optional<String> earlierHeader(Map<String, String> match, String name) {
            return earlier.apply(match, name);
        }
    }

    private static Arrival withoutContent(Arrival arrival) {
        return new Arrival(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                arrival.deliveryKey(),
                arrival.onlyRemoves(),
                arrival.headers(),
                noContent());
    }

    private static byte[] noContent() {
        return "{}".getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, String> joined(Map<String, String> stored, Map<String, String> added) {
        var headers = new LinkedHashMap<>(stored);
        headers.putAll(added);
        return headers;
    }
}
