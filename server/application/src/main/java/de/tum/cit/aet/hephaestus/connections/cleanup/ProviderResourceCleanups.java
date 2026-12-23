package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Captures the removal of what a connection leaves at its provider, in the transaction of the caller. What another active
 * connection still holds stays. The caller holds the identity locks, except for {@link #capture(Connection)}, which
 * takes them.
 */
@Service
class ProviderResourceCleanups {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final ProviderResourceOperations coordination;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ProviderResourceCleanups(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ConnectionRepository connections,
            ConnectionResources resources,
            ProviderResourceOperations coordination,
            ApplicationEventPublisher events,
            Clock clock) {
        this.operations = operations;
        this.references = references;
        this.connections = connections;
        this.resources = resources;
        this.coordination = coordination;
        this.events = events;
        this.clock = clock;
    }

    void capture(Connection connection) {
        List<Resource> targets = resources.held(connection);
        coordination.lockIdentities(targets);
        boolean earlierCallUntracked = !connection.providerOperationWasCaptured()
                && connection.getState() == ConnectionState.DISCONNECTED
                && connection.getProviderResourceCleanupRequestedAt() != null;
        for (Resource target : targets) {
            if (heldElsewhere(connection, target)) continue;
            ProviderResourceOperation operation = operations
                    .findByIdentityHash(target.identity())
                    .orElseGet(() -> operations.save(
                            earlierCallUntracked
                                    ? ProviderResourceOperation.untrackedRemoval(target, clock.instant())
                                    : new ProviderResourceOperation(target, clock.instant())));
            if (references
                    .findByWorkspaceIdAndConnection_IdAndOperation_Id(
                            connection.getWorkspaceId(), connection.getId(), operation.getId())
                    .isEmpty()) {
                references.save(new ProviderResourceOperationOwner(connection, operation));
            }
            events.publishEvent(new ProviderResourceCleanupRequested(operation.getId()));
        }
    }

    void captureDisplaced(Connection owner, WebhookSet held, WebhookSet next) {
        Set<String> kept = resources.hookResources(owner.getKind(), owner.getConfig(), next).stream()
                .map(Resource::identity)
                .collect(Collectors.toSet());
        resources.hookResources(owner.getKind(), owner.getConfig(), held).stream()
                .filter(resource -> !kept.contains(resource.identity()))
                .forEach(displaced -> capture(owner, displaced));
    }

    /**
     * Skips a resource that an active connection holds, {@code owner} included. Without an {@code owner}, whose
     * workspace was removed, only the pseudonymous identity stays for an instance admin.
     */
    void capture(@Nullable Connection owner, Resource resource) {
        if (heldByLiveConnection(null, resource)) return;
        ProviderResourceOperation operation = operations
                .findByIdentityHash(resource.identity())
                .orElseGet(() -> operations.save(new ProviderResourceOperation(resource, clock.instant())));
        if (owner != null
                && references
                        .findByWorkspaceIdAndConnection_IdAndOperation_Id(
                                owner.getWorkspaceId(), owner.getId(), operation.getId())
                        .isEmpty()) {

            references.save(new ProviderResourceOperationOwner(owner, operation));
        }
        events.publishEvent(new ProviderResourceCleanupRequested(operation.getId()));
    }

    private boolean heldElsewhere(Connection removing, Resource target) {
        return heldByLiveConnection(removing.getId(), target);
    }

    private boolean heldByLiveConnection(@Nullable Long removingId, Resource target) {
        if (target.type().hookTarget().isPresent()) {
            return resources.hookOwners(target).stream()
                    .filter(owner -> owner.getState() == ConnectionState.ACTIVE)
                    .anyMatch(owner -> !Objects.equals(owner.getId(), removingId));
        }
        return connections.findAllByKindAndState(target.kind(), ConnectionState.ACTIVE).stream()
                .filter(owner -> !Objects.equals(owner.getId(), removingId))
                .flatMap(owner -> resources.namedBy(owner.toRef(), owner.getConfig(), null).stream())
                .anyMatch(owned -> resources.overlaps(owned, target));
    }
}
