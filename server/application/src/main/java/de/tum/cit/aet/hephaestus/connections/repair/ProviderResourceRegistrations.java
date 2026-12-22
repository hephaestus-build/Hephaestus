package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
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
    private final ProviderResourceRepairs coordination;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRegistrations(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ConnectionHooks hooks,
            ProviderResourceRepairs coordination,
            ApplicationEventPublisher events,
            Clock clock) {
        this.repairs = repairs;
        this.references = references;
        this.connections = connections;
        this.hooks = hooks;
        this.coordination = coordination;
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
        return prepareCompletion(expected, config, credential, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Connection prepareCredentialCompletion(
            Connection expected,
            ConnectionConfig config,
            @Nullable CredentialBundle credential,
            @Nullable UUID exchangeAttempt) {
        return prepareCompletion(expected, config, credential, exchangeAttempt);
    }

    private Connection prepareCompletion(
            Connection expected,
            ConnectionConfig config,
            @Nullable CredentialBundle credential,
            @Nullable UUID exchangeAttempt) {
        long expectedGeneration = expected.getLifecycleGeneration();
        Long expectedVersion = expected.getVersion();
        Connection current = connections
                .findByIdAndWorkspaceId(expected.getId(), expected.getWorkspaceId())
                .orElseThrow();
        coordination.lockAdoptableChange(current, config, credential, exchangeAttempt);
        connections.acquireLifecycleLock(current.getId(), current.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(current);
        if (current.getLifecycleGeneration() != expectedGeneration
                || !Objects.equals(current.getVersion(), expectedVersion)) {
            throw new IllegalStateException("This connection request was superseded. Start a new connection.");
        }
        boolean pendingTeardown =
                current.getState() == IntegrationState.UNINSTALLED && current.getProviderTeardownRequestedAt() != null;
        if (pendingTeardown && !current.providerRepairWasCaptured()) {
            captureRemoval(current);
        }
        return current;
    }

    /** Called before state/config/credentials are cleared, in the transaction that disconnects. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRemoval(Connection connection) {
        captureRemoval(connection);
    }

    private void captureRemoval(Connection connection) {
        List<Resource> targets = held(connection);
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
        if (!repairs.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        lockAsRead(owner, lifecycleGeneration, credentialsGeneration, read, List.of(registration));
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
        var locks = new ArrayList<>(coordination.hookResources(owner.getKind(), owner.getConfig(), read));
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

    private List<Resource> held(Connection owner) {
        return coordination.held(owner);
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
                .ifPresent(connection -> locks.addAll(held(connection)));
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
            created.values().forEach(late -> requestCapturedRemoval(owner, late));
        }
        references.deleteAll(requested);
        repairs.deleteAll(repairs.findAllById(created.keySet()));
        return adopted;
    }

    private void adopt(Connection owner, Collection<Resource> created, UnaryOperator<HookSet> update) {
        HookSet held = hooks.of(owner);
        HookSet next = update.apply(held);
        if (!resources(owner, next).containsAll(created)) {
            throw new IllegalArgumentException("An adoption must store every hook that its registrations created");
        }
        coordination.requireAdoptableHooks(created);
        hooks.replace(owner, held, next);
        owner.setConfig(owner.getConfig().withHooksAdopted(Objects.equals(held.registration(), next.registration())));
        captureDisplaced(owner, held, next);
    }

    private List<Resource> resources(Connection owner, HookSet set) {
        return coordination.hookResources(owner.getKind(), owner.getConfig(), set);
    }

    private void captureDisplaced(Connection owner, HookSet held, HookSet next) {
        Set<String> kept =
                resources(owner, next).stream().map(Resource::identity).collect(Collectors.toSet());
        resources(owner, held).stream()
                .filter(resource -> !kept.contains(resource.identity()))
                .forEach(displaced -> requestCapturedRemoval(owner, displaced));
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
            for (Resource resource : discovered) requestCapturedRemoval(reference.getConnection(), resource);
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
        HookSet next = read.without(released);
        store(owner, read, next);
        captureDisplaced(owner, read, next);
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
        Set<Long> holders = coordination.hookOwners(resource).stream()
                .map(Connection::getId)
                .collect(Collectors.toSet());
        for (var reference : references.findByRepair_Id(repairId).stream()
                .sorted(Comparator.comparing(ref -> ref.getConnection().getId()))
                .toList()) {
            Connection owner = reference.getConnection();
            connections.acquireLifecycleLock(owner.getId(), reference.getWorkspaceId());
            Objects.requireNonNull(entityManager).refresh(owner);
            if (owner.getState() == IntegrationState.ACTIVE || !holders.contains(owner.getId())) continue;
            HookSet held = hooks.of(owner);
            HookSet next = held.without(hook -> coordination
                    .hookResource(owner.getKind(), owner.getConfig(), held, hook)
                    .identity()
                    .equals(resource.identity()));
            store(owner, held, next);
        }
    }

    /**
     * Skips a resource that an active connection holds, {@code owner} included. Without an {@code owner}, whose
     * workspace was removed, only the pseudonymous identity stays for an instance admin.
     */
    private void requestCapturedRemoval(@Nullable Connection owner, Resource resource) {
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
            return coordination.hookOwners(target).stream()
                    .filter(owner -> owner.getState() == IntegrationState.ACTIVE)
                    .anyMatch(owner -> !Objects.equals(owner.getId(), removingId));
        }
        return connections.findAllByKindAndState(target.kind(), IntegrationState.ACTIVE).stream()
                .filter(owner -> !Objects.equals(owner.getId(), removingId))
                .flatMap(owner -> coordination.resources(owner.toRef(), owner.getConfig(), null).stream())
                .anyMatch(owned -> coordination.overlaps(owned, target));
    }
}
