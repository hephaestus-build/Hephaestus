package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.Owner;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records what must be removed at a provider. The caller decided that no active connection holds the resource, and that
 * stays true: no connection adopts it before its removal ends ({@link ProviderResourceOperations#isPending}).
 */
@Service
public class ProviderResourceCleanups {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ProviderResourceOwners owners;
    private final ProviderResourceOperations coordination;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceCleanups(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ProviderResourceOwners owners,
            ProviderResourceOperations coordination,
            ApplicationEventPublisher events,
            Clock clock) {
        this.operations = operations;
        this.references = references;
        this.owners = owners;
        this.coordination = coordination;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Requests the removal of {@code resource} in the transaction of the caller, which holds its identity lock. Without
     * a {@code connection}, whose workspace was removed, only the pseudonymous identity stays for an instance admin.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void request(@Nullable RequestingConnection connection, ProviderResource resource) {
        request(connection, resource, new ProviderResourceOperation(resource, clock.instant()));
    }

    /** As {@link #request(RequestingConnection, ProviderResource)}, when an earlier release can have sent it already. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestUntracked(RequestingConnection connection, ProviderResource resource) {
        request(connection, resource, ProviderResourceOperation.untrackedRemoval(resource, clock.instant()));
    }

    private void request(
            @Nullable RequestingConnection connection, ProviderResource resource, ProviderResourceOperation first) {
        ProviderResourceOperation operation =
                operations.findByIdentityHash(resource.identity()).orElseGet(() -> operations.save(first));
        if (connection != null
                && references
                        .findByWorkspaceIdAndConnectionIdAndOperation_Id(
                                connection.workspaceId(), connection.connectionId(), operation.getId())
                        .isEmpty()) {
            references.save(new ProviderResourceOperationOwner(connection, operation));
        }
        events.publishEvent(new ProviderResourceCleanupRequested(operation.getId()));
    }

    /**
     * Requests the removal of what a registration created without an answer. No connection holds any of it: an adoption
     * closes its registration in the same transaction, and this reads the registration again under the same lock.
     */
    @Transactional
    public void recordDiscovered(UUID registrationId, List<ProviderResource> discovered) {
        ProviderResourceOperation registration =
                operations.findById(registrationId).orElse(null);
        if (registration == null) return;
        var locks = new ArrayList<>(discovered);
        locks.add(registration.resource());
        coordination.coordinate(locks);
        Objects.requireNonNull(entityManager).clear();
        registration = operations.findById(registrationId).orElse(null);
        if (registration == null) return;
        // An empty listing does not exclude a timed-out creation completing later.
        registration.transition(ProviderResourceOperationState.AWAITING_CONFIRMATION, clock.instant());
        owners.in(
                owners.of(List.of(registrationId)).stream()
                        .map(Owner::workspaceId)
                        .toList(),
                workspace -> {
                    for (var reference : references.findByWorkspaceIdAndOperationId(workspace, registrationId)) {
                        for (ProviderResource resource : discovered)
                            request(
                                    reference.requestedBy(),
                                    resource,
                                    new ProviderResourceOperation(resource, clock.instant()));
                    }
                });
        // The owners belong to several workspaces. None of them may stay for a write under another binding.
        entityManager.clear();
    }
}
