package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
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
class ProviderResourceRemovals {
    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final ProviderResourceRepairs coordination;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ProviderResourceRemovals(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ConnectionResources resources,
            ProviderResourceRepairs coordination,
            ApplicationEventPublisher events,
            Clock clock) {
        this.repairs = repairs;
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
        boolean earlierCallUntracked = !connection.providerRepairWasCaptured()
                && connection.getState() == IntegrationState.UNINSTALLED
                && connection.getProviderTeardownRequestedAt() != null;
        for (Resource target : targets) {
            if (heldElsewhere(connection, target)) continue;
            ProviderResourceRepair repair = repairs.findByIdentityHash(target.identity())
                    .orElseGet(() -> repairs.save(
                            earlierCallUntracked
                                    ? ProviderResourceRepair.untrackedRemoval(target, clock.instant())
                                    : new ProviderResourceRepair(target, clock.instant())));
            if (references
                    .findByWorkspaceIdAndConnection_IdAndRepair_Id(
                            connection.getWorkspaceId(), connection.getId(), repair.getId())
                    .isEmpty()) {
                references.save(new ConnectionProviderRepair(connection, repair));
            }
            events.publishEvent(new ProviderResourceRepairRequested(repair.getId()));
        }
    }

    void captureDisplaced(Connection owner, HookSet held, HookSet next) {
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
        ProviderResourceRepair repair = repairs.findByIdentityHash(resource.identity())
                .orElseGet(() -> repairs.save(new ProviderResourceRepair(resource, clock.instant())));
        if (owner != null
                && references
                        .findByWorkspaceIdAndConnection_IdAndRepair_Id(
                                owner.getWorkspaceId(), owner.getId(), repair.getId())
                        .isEmpty()) {

            references.save(new ConnectionProviderRepair(owner, repair));
        }
        events.publishEvent(new ProviderResourceRepairRequested(repair.getId()));
    }

    private boolean heldElsewhere(Connection removing, Resource target) {
        return heldByLiveConnection(removing.getId(), target);
    }

    private boolean heldByLiveConnection(@Nullable Long removingId, Resource target) {
        if (target.type().hookTarget().isPresent()) {
            return resources.hookOwners(target).stream()
                    .filter(owner -> owner.getState() == IntegrationState.ACTIVE)
                    .anyMatch(owner -> !Objects.equals(owner.getId(), removingId));
        }
        return connections.findAllByKindAndState(target.kind(), IntegrationState.ACTIVE).stream()
                .filter(owner -> !Objects.equals(owner.getId(), removingId))
                .flatMap(owner -> resources.namedBy(owner.toRef(), owner.getConfig(), null).stream())
                .anyMatch(owned -> resources.overlaps(owned, target));
    }
}
