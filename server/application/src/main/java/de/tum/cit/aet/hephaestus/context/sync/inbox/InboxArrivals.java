package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stores a verified event that an admission decides about in the transaction of the receiver. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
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
            ProviderEvent.Details details,
            byte[] payload) {}

    private final ProviderEventRepository events;
    private final ProviderEventStore queue;
    private final ProviderEventNotifications notifications;
    private final ProviderEventSubjects subjects;
    private final OwnerScope owners;
    private final EntityManager entities;

    /**
     * Asks the admission about an event that the inbox does not hold yet, and does what it answers.
     *
     * @return whether the inbox holds one more row
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean receive(Arrival arrival, EventAdmission admission) {
        long workspaceId = Objects.requireNonNull(arrival.workspaceId());
        var added = new AtomicBoolean();
        entities.flush();
        // One delivery can reach connections of several workspaces in one transaction.
        owners.inWorkspaceJob(workspaceId, () -> {
            added.set(receive(workspaceId, arrival, admission));
            entities.flush();
        });
        return added.get();
    }

    private boolean receive(long workspaceId, Arrival arrival, EventAdmission admission) {
        events.boundLocks(admission.lockWait().toMillis() + "ms");
        // The row comes first, so a repeated delivery asks nobody. It gets the content only when the answer allows it.
        var stored = events.storeHandled(queue.row(withoutContent(arrival), null));
        if (stored.isEmpty()) return false;
        long id = stored.get().getId();
        var key = subjects.parse(arrival.subject()).orElseThrow();
        String tool = arrival.provider().path();
        var event = new Event(
                tool,
                key.eventType(),
                workspaceId,
                stored.get().getReceivedAt(),
                ProviderEvent.contentAsText(arrival.payload()),
                null,
                arrival.details().connectionId());
        Answer answer = admission.receive(event);
        int changed = switch (answer) {
            case Answer.StoreNothing() -> events.deleteHandled(workspaceId, id);
            case Answer.Consumed() -> 1;
            case Answer.Later(var reduced) ->
                enqueue(
                        workspaceId,
                        id,
                        key,
                        reduced == null ? arrival.payload() : reduced.getBytes(StandardCharsets.UTF_8));
        };
        if (changed != 1) throw new IllegalStateException("The row " + id + " of an arriving event is gone");
        return !(answer instanceof Answer.StoreNothing);
    }

    private int enqueue(long workspaceId, long id, EventTypeKey key, byte[] payload) {
        int queued = events.enqueueHandled(workspaceId, id, key.handlerKey(), payload);
        if (queued > 0) notifications.queuedAfterCommit();
        return queued;
    }

    private static Arrival withoutContent(Arrival arrival) {
        return new Arrival(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                arrival.deliveryKey(),
                arrival.onlyRemoves(),
                arrival.details(),
                noContent());
    }

    private static byte[] noContent() {
        return "{}".getBytes(StandardCharsets.UTF_8);
    }
}
