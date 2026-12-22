package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records the provider resources that a connection leaves to repair: removals captured when a connection disconnects
 * or completes new credentials, and the registration, ownership and release of its hooks. Identity locks
 * and adoption checks come from {@link ProviderResourceRepairs}.
 */
@Service
public class ProviderResourceRegistrations {
    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionRepository connections;
    private final ConnectionHooks hooks;
    private final ConnectionResources resources;
    private final ProviderResourceRepairs coordination;
    private final ProviderResourceRemovals removals;
    private final ProviderChangesQuery providerChanges;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRegistrations(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ConnectionHooks hooks,
            ConnectionResources resources,
            ProviderResourceRepairs coordination,
            ProviderResourceRemovals removals,
            ProviderChangesQuery providerChanges,
            ApplicationEventPublisher events,
            Clock clock) {
        this.repairs = repairs;
        this.references = references;
        this.connections = connections;
        this.hooks = hooks;
        this.resources = resources;
        this.coordination = coordination;
        this.removals = removals;
        this.providerChanges = providerChanges;
        this.events = events;
        this.clock = clock;
    }

    /** The hooks that the connection holds now. */
    public HookSet hooks(long workspaceId, long connectionId) {
        return hooks.find(workspaceId, connectionId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Connection prepareCredentialCompletion(
            Connection expected, ConnectionConfig config, @Nullable CredentialBundle credential) {
        long expectedGeneration = expected.getLifecycleGeneration();
        Long expectedVersion = expected.getVersion();
        Connection current = connections
                .findByIdAndWorkspaceId(expected.getId(), expected.getWorkspaceId())
                .orElseThrow();
        coordination.requireAdoptableChange(current, config, credential);
        connections.acquireLifecycleLock(current.getId(), current.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(current);
        if (current.getLifecycleGeneration() != expectedGeneration
                || !Objects.equals(current.getVersion(), expectedVersion)) {
            throw new IllegalStateException("This connection request was superseded. Start a new connection.");
        }
        boolean pendingTeardown =
                current.getState() == IntegrationState.UNINSTALLED && current.getProviderTeardownRequestedAt() != null;
        if (pendingTeardown && !current.providerRepairWasCaptured()) {
            removals.capture(current);
        }
        return current;
    }

    /** Called before state/config/credentials are cleared, in the transaction that disconnects. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRemoval(Connection connection) {
        removals.capture(connection);
    }

    /** Refuses a call to a provider while a database migration runs or waits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoMigration() {
        refuseDuringMigration();
    }

    private void refuseDuringMigration() {
        if (!repairs.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
    }

    /**
     * Records the intent to create a hook. The caller must finish this transaction before it sends the creation
     * request. The generations and {@code read} are the ones that the caller read before its first provider call, so a
     * connection that changed since then, or that holds other hooks now, registers nothing.
     *
     * @throws ObjectOptimisticLockingFailureException when the connection or its hooks changed, or it is not active
     */
    @Transactional
    public UUID beginRegistration(
            long workspaceId,
            long connectionId,
            long lifecycleGeneration,
            long credentialsGeneration,
            HookSet read,
            Resource registration) {
        if (registration.type() != ProviderResourceAdapter.ResourceType.REGISTRATION) {
            throw new IllegalArgumentException("A registration requires an ownership marker");
        }
        // A registration writes to the provider across transactions, so none starts during a migration.
        refuseDuringMigration();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        lockAsRead(owner, lifecycleGeneration, credentialsGeneration, read, List.of(registration));
        requireProviderChanges();
        ProviderResourceRepair repair = repairs.save(new ProviderResourceRepair(registration, clock.instant()));
        references.save(new ConnectionProviderRepair(owner, repair));
        events.publishEvent(new ProviderResourceRepairRequested(repair.getId()));
        return repair.getId();
    }

    /**
     * Locks {@code owner} and requires that it is still the active connection that the caller read: the same lifecycle
     * and credential generations, and exactly the hooks of {@code read}.
     */
    private void lockAsRead(
            Connection owner,
            long lifecycleGeneration,
            long credentialsGeneration,
            HookSet read,
            List<Resource> additional) {
        long connectionId = Objects.requireNonNull(owner.getId());
        var locks = new ArrayList<>(resources.hookResources(owner.getKind(), owner.getConfig(), read));
        locks.addAll(additional);
        coordination.lockIdentities(locks);
        connections.acquireLifecycleLock(connectionId, owner.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(owner);
        if (owner.getState() != IntegrationState.ACTIVE
                || owner.getLifecycleGeneration() != lifecycleGeneration
                || owner.getCredentialsGeneration() != credentialsGeneration
                || !read.equals(hooks.of(owner))) {
            throw new ObjectOptimisticLockingFailureException(Connection.class, connectionId);
        }
    }

    /** {@link #completeRegistrations} for one hook. */
    @Transactional
    public boolean completeRegistration(
            long workspaceId, long connectionId, UUID repairId, Resource created, UnaryOperator<HookSet> update) {
        return settle(workspaceId, connectionId, Map.of(repairId, created), update);
    }

    /**
     * Adopts the created hooks, by registration, if the connection is still the one that requested all of them.
     * {@code update} gives the hooks to store. The same transaction captures the removal of each hook that it displaces,
     * so a hook is never retired before its replacement is stored. A superseded result changes no stored hook and
     * captures the removal of only the created hooks. A registration that discovery already read counts as superseded, because
     * discovery can have removed its hook.
     *
     * @return whether the hooks were adopted
     */
    @Transactional
    public boolean completeRegistrations(
            long workspaceId, long connectionId, Map<UUID, Resource> created, UnaryOperator<HookSet> update) {
        return settle(workspaceId, connectionId, created, update);
    }

    /** Closes a registration that will not be adopted and captures the removal of {@code created}, the hook it made. */
    @Transactional
    public void discardRegistration(long workspaceId, long connectionId, UUID repairId, Resource created) {
        settle(workspaceId, connectionId, Map.of(repairId, created), null);
    }

    /** Closes registrations whose created hooks are known. Without {@code update}, none is adopted. */
    private boolean settle(
            long workspaceId, long connectionId, Map<UUID, Resource> created, @Nullable UnaryOperator<HookSet> update) {
        var locks = new ArrayList<>(created.values());
        repairs.findAllById(created.keySet()).forEach(registration -> locks.add(registration.resource()));
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .ifPresent(connection -> locks.addAll(resources.held(connection)));
        coordination.lockIdentities(locks);
        connections.findAndLockLifecycleConnection(connectionId, workspaceId);
        // Discovery, a disconnect or an erasure can have changed any of these before the locks were taken.
        Objects.requireNonNull(entityManager).clear();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        List<ConnectionProviderRepair> requested = new ArrayList<>();
        created.forEach((repairId, hook) -> references
                .findByWorkspaceIdAndConnection_IdAndRepair_Id(workspaceId, connectionId, repairId)
                .ifPresent(reference -> {
                    requireCreatedBy(reference.getRepair().resource(), hook);
                    requested.add(reference);
                }));
        boolean adopted = false;
        if (update != null
                && owner != null
                && requested.size() == created.size()
                && stillRequestedBy(owner, requested)) {
            adopt(owner, created.values(), update);
            adopted = true;
        } else {
            created.values().forEach(late -> removals.capture(owner, late));
        }
        references.deleteAll(requested);
        repairs.deleteAll(repairs.findAllById(created.keySet()));
        return adopted;
    }

    private void adopt(Connection owner, Collection<Resource> created, UnaryOperator<HookSet> update) {
        HookSet held = hooks.of(owner);
        HookSet next = update.apply(held);
        if (!resources.hookResources(owner.getKind(), owner.getConfig(), next).containsAll(created)) {
            throw new IllegalArgumentException("An adoption must store every hook that its registrations created");
        }
        coordination.requireAdoptableHooks(created);
        hooks.replace(owner, held, next);
        owner.setConfig(owner.getConfig().withHooksAdopted(Objects.equals(held.registration(), next.registration())));
        removals.captureDisplaced(owner, held, next);
    }

    private static boolean stillRequestedBy(Connection owner, List<ConnectionProviderRepair> requested) {
        return owner.getState() == IntegrationState.ACTIVE
                && requested.stream()
                        .allMatch(reference ->
                                reference.getRepair().getState() == ProviderResourceRepair.State.REGISTERING
                                        && Objects.equals(owner.getVersion(), reference.getConnectionVersion())
                                        && owner.getLifecycleGeneration() == reference.getLifecycleGeneration()
                                        && owner.getCredentialsGeneration() == reference.getCredentialsGeneration());
    }

    /** A created hook keeps the origin, parent and ownership of its registration, whatever the connection is now. */
    private static void requireCreatedBy(Resource registration, Resource created) {
        if (registration.kind() != created.kind()
                || !registration.origin().equals(created.origin())
                || !registration.parentId().equals(created.parentId())
                || !Objects.equals(registration.ownershipHash(), created.ownershipHash())) {
            throw new IllegalArgumentException("A created hook must have the identity of its registration");
        }
    }

    /**
     * Closes a registration that created nothing, because its request was never sent or the provider refused it. It
     * changes no other resource. An unknown outcome must stay open instead, so that discovery can find a late hook.
     */
    @Transactional
    public void cancelRegistration(long workspaceId, long connectionId, UUID repairId) {
        ConnectionProviderRepair reference = references
                .findByWorkspaceIdAndConnection_IdAndRepair_Id(workspaceId, connectionId, repairId)
                .orElse(null);
        if (reference == null) return;
        coordination.lockIdentities(List.of(reference.getRepair().resource()));
        Objects.requireNonNull(entityManager).clear();
        references
                .findByWorkspaceIdAndConnection_IdAndRepair_Id(workspaceId, connectionId, repairId)
                .ifPresent(current -> {
                    references.delete(current);
                    repairs.delete(current.getRepair());
                });
    }

    /**
     * Records the ownership of a hook that the active connection already holds without one, as read back from the
     * provider. It changes no resource identity, so it starts no repair. It refuses a connection that changed since
     * {@code version}.
     *
     * @return whether the ownership was recorded
     */
    @Transactional
    public boolean recordOwnership(
            long workspaceId, long connectionId, @Nullable Long version, UUID hook, String ownershipHash) {
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        coordination.lockIdentities(owner);
        connections.acquireLifecycleLock(connectionId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(owner);
        if (owner.getState() != IntegrationState.ACTIVE || !Objects.equals(owner.getVersion(), version)) return false;
        HookSet held = hooks.of(owner);
        HookSet next = held.withOwnership(hook, ownershipHash);
        if (next.equals(held)) return false;
        hooks.replace(owner, held, next);
        return true;
    }

    @Transactional
    public void recordDiscovered(UUID registrationId, List<Resource> discovered) {
        ProviderResourceRepair registration = repairs.findById(registrationId).orElse(null);
        if (registration == null) return;
        var locks = new ArrayList<>(discovered);
        locks.add(registration.resource());
        coordination.lockIdentities(locks);
        Objects.requireNonNull(entityManager).clear();
        registration = repairs.findById(registrationId).orElse(null);
        if (registration == null) return;
        for (ConnectionProviderRepair reference : references.findByRepair_Id(registrationId)) {
            connections.acquireLifecycleLock(reference.getConnection().getId(), reference.getWorkspaceId());
            for (Resource resource : discovered) removals.capture(reference.getConnection(), resource);
        }
        // An empty listing does not exclude a timed-out creation completing later.
        registration.transition(ProviderResourceRepair.State.AWAITING_CONFIRMATION, clock.instant());
    }

    /**
     * Drops the hooks that an active connection no longer needs, and captures the removal of each one in the same
     * transaction. Like {@link #beginRegistration}, it changes only the connection that
     * the caller read, so a stale reconcile cannot drop a newer hook.
     *
     * @throws ObjectOptimisticLockingFailureException when the connection or its hooks changed, or it is not active
     */
    @Transactional
    public void releaseHooks(
            long workspaceId,
            long connectionId,
            long lifecycleGeneration,
            long credentialsGeneration,
            HookSet read,
            Predicate<HookSet.Hook> released) {
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        lockAsRead(owner, lifecycleGeneration, credentialsGeneration, read, List.of());
        requireProviderChanges();
        HookSet next = read.without(released);
        store(owner, read, next);
        removals.captureDisplaced(owner, read, next);
    }

    /** Stores fewer hooks. A connection without hooks no longer records how its deliveries failed. */
    private void store(Connection owner, HookSet held, HookSet next) {
        hooks.replace(owner, held, next);
        if (next.hooks().isEmpty()) owner.setConfig(owner.getConfig().withoutHooks());
    }

    /**
     * Deletes the stored hooks of a connection that disconnects without waiting for their removal, or that starts to
     * work again and registers new ones. The caller holds the lifecycle lock and has captured their removal.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetHooks(Connection owner) {
        store(owner, hooks.of(owner), HookSet.NONE);
    }

    /**
     * Deletes the stored hook whose removal is complete, so that a disconnected connection keeps only the hooks that
     * still wait for theirs.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void clearCompletedHook(UUID repairId, Resource resource) {
        Set<Long> holders =
                resources.hookOwners(resource).stream().map(Connection::getId).collect(Collectors.toSet());
        for (var reference : references.findByRepair_Id(repairId).stream()
                .sorted(Comparator.comparing(ref -> ref.getConnection().getId()))
                .toList()) {
            Connection owner = reference.getConnection();
            connections.acquireLifecycleLock(owner.getId(), reference.getWorkspaceId());
            Objects.requireNonNull(entityManager).refresh(owner);
            if (owner.getState() == IntegrationState.ACTIVE || !holders.contains(owner.getId())) continue;
            HookSet held = hooks.of(owner);
            HookSet next = held.without(hook -> resources
                    .hookResource(owner.getKind(), owner.getConfig(), held, hook)
                    .identity()
                    .equals(resource.identity()));
            store(owner, held, next);
        }
    }

    /** Asked after the wait for the locks, so a hold that commits meanwhile stops the change. */
    private void requireProviderChanges() {
        if (!providerChanges.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
    }
}
