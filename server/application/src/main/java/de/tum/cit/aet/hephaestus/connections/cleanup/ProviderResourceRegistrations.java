package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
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
 * Records the provider resources that a connection leaves to remove: removals captured when a connection disconnects
 * or completes new credentials, and the registration, ownership and release of its webhooks. Identity locks
 * and adoption checks come from {@link ProviderResourceOperations}.
 */
@Service
public class ProviderResourceRegistrations {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ConnectionRepository connections;
    private final ConnectionWebhooks webhooks;
    private final ConnectionResources resources;
    private final ProviderResourceOperations coordination;
    private final ProviderResourceCleanups cleanups;
    private final ProviderChangesQuery providerChanges;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRegistrations(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            ConnectionResources resources,
            ProviderResourceOperations coordination,
            ProviderResourceCleanups cleanups,
            ProviderChangesQuery providerChanges,
            ApplicationEventPublisher events,
            Clock clock) {
        this.operations = operations;
        this.references = references;
        this.connections = connections;
        this.webhooks = webhooks;
        this.resources = resources;
        this.coordination = coordination;
        this.cleanups = cleanups;
        this.providerChanges = providerChanges;
        this.events = events;
        this.clock = clock;
    }

    /** The webhooks that the connection holds now. */
    public WebhookSet hooks(long workspaceId, long connectionId) {
        return webhooks.find(workspaceId, connectionId);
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
        boolean pendingRemoval = current.getState() == ConnectionState.DISCONNECTED
                && current.getProviderResourceCleanupRequestedAt() != null;
        if (pendingRemoval && !current.providerOperationWasCaptured()) {
            cleanups.capture(current);
        }
        return current;
    }

    /** Called before state/config/credentials are cleared, in the transaction that disconnects. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRemoval(Connection connection) {
        cleanups.capture(connection);
    }

    /** Refuses a call to a provider while a database migration runs or waits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoMigration() {
        refuseDuringMigration();
    }

    private void refuseDuringMigration() {
        if (!operations.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
    }

    /**
     * Records the intent to create a webhook. The caller must finish this transaction before it sends the creation
     * request. The generations and {@code read} are the ones that the caller read before its first provider call, so a
     * connection that changed since then, or that holds other webhooks now, registers nothing.
     *
     * @throws ObjectOptimisticLockingFailureException when the connection or its webhooks changed, or it is not active
     */
    @Transactional
    public UUID beginRegistration(
            long workspaceId,
            long connectionId,
            long lifecycleGeneration,
            long credentialsGeneration,
            WebhookSet read,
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
        ProviderResourceOperation operation =
                operations.save(new ProviderResourceOperation(registration, clock.instant()));
        references.save(new ProviderResourceOperationOwner(owner, operation));
        events.publishEvent(new ProviderResourceCleanupRequested(operation.getId()));
        return operation.getId();
    }

    /**
     * Locks {@code owner} and requires that it is still the active connection that the caller read: the same lifecycle
     * and credential generations, and exactly the webhooks of {@code read}.
     */
    private void lockAsRead(
            Connection owner,
            long lifecycleGeneration,
            long credentialsGeneration,
            WebhookSet read,
            List<Resource> additional) {
        long connectionId = Objects.requireNonNull(owner.getId());
        var locks = new ArrayList<>(resources.hookResources(owner.getKind(), owner.getConfig(), read));
        locks.addAll(additional);
        coordination.lockIdentities(locks);
        connections.acquireLifecycleLock(connectionId, owner.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(owner);
        if (owner.getState() != ConnectionState.ACTIVE
                || owner.getLifecycleGeneration() != lifecycleGeneration
                || owner.getCredentialsGeneration() != credentialsGeneration
                || !read.equals(webhooks.of(owner))) {
            throw new ObjectOptimisticLockingFailureException(Connection.class, connectionId);
        }
    }

    /** {@link #completeRegistrations} for one webhook. */
    @Transactional
    public boolean completeRegistration(
            long workspaceId, long connectionId, UUID operationId, Resource created, UnaryOperator<WebhookSet> update) {
        return settle(workspaceId, connectionId, Map.of(operationId, created), update);
    }

    /**
     * Adopts the created webhooks, by registration, if the connection is still the one that requested all of them.
     * {@code update} gives the webhooks to store. The same transaction captures the removal of each webhook that it displaces,
     * so a webhook is never retired before its replacement is stored. A superseded result changes no stored webhook and
     * captures the removal of only the created webhooks. A registration that discovery already read counts as superseded, because
     * discovery can have removed its webhook.
     *
     * @return whether the webhooks were adopted
     */
    @Transactional
    public boolean completeRegistrations(
            long workspaceId, long connectionId, Map<UUID, Resource> created, UnaryOperator<WebhookSet> update) {
        return settle(workspaceId, connectionId, created, update);
    }

    /** Closes a registration that will not be adopted and captures the removal of {@code created}, the webhook it made. */
    @Transactional
    public void discardRegistration(long workspaceId, long connectionId, UUID operationId, Resource created) {
        settle(workspaceId, connectionId, Map.of(operationId, created), null);
    }

    /** Closes registrations whose created webhooks are known. Without {@code update}, none is adopted. */
    private boolean settle(
            long workspaceId,
            long connectionId,
            Map<UUID, Resource> created,
            @Nullable UnaryOperator<WebhookSet> update) {
        var locks = new ArrayList<>(created.values());
        operations.findAllById(created.keySet()).forEach(registration -> locks.add(registration.resource()));
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .ifPresent(connection -> locks.addAll(resources.held(connection)));
        coordination.lockIdentities(locks);
        connections.findAndLockLifecycleConnection(connectionId, workspaceId);
        // Discovery, a disconnect or an erasure can have changed any of these before the locks were taken.
        Objects.requireNonNull(entityManager).clear();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        List<ProviderResourceOperationOwner> requested = new ArrayList<>();
        created.forEach((operationId, hook) -> references
                .findByWorkspaceIdAndConnection_IdAndOperation_Id(workspaceId, connectionId, operationId)
                .ifPresent(reference -> {
                    requireCreatedBy(reference.getOperation().resource(), hook);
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
            created.values().forEach(late -> cleanups.capture(owner, late));
        }
        references.deleteAll(requested);
        operations.deleteAll(operations.findAllById(created.keySet()));
        return adopted;
    }

    private void adopt(Connection owner, Collection<Resource> created, UnaryOperator<WebhookSet> update) {
        WebhookSet held = webhooks.of(owner);
        WebhookSet next = update.apply(held);
        if (!resources.hookResources(owner.getKind(), owner.getConfig(), next).containsAll(created)) {
            throw new IllegalArgumentException("An adoption must store every webhook that its registrations created");
        }
        coordination.requireAdoptableHooks(created);
        webhooks.replace(owner, held, next);
        if (!Objects.equals(held.registration(), next.registration())) owner.endDeliveryProblems();
        cleanups.captureDisplaced(owner, held, next);
    }

    private static boolean stillRequestedBy(Connection owner, List<ProviderResourceOperationOwner> requested) {
        return owner.getState() == ConnectionState.ACTIVE
                && requested.stream()
                        .allMatch(reference ->
                                reference.getOperation().getState() == ProviderResourceOperation.State.REGISTERING
                                        && Objects.equals(owner.getVersion(), reference.getConnectionVersion())
                                        && owner.getLifecycleGeneration() == reference.getLifecycleGeneration()
                                        && owner.getCredentialsGeneration() == reference.getCredentialsGeneration());
    }

    /** A created webhook keeps the origin, parent and ownership of its registration, whatever the connection is now. */
    private static void requireCreatedBy(Resource registration, Resource created) {
        if (registration.kind() != created.kind()
                || !registration.origin().equals(created.origin())
                || !registration.parentId().equals(created.parentId())
                || !Objects.equals(registration.ownershipHash(), created.ownershipHash())) {
            throw new IllegalArgumentException("A created webhook must have the identity of its registration");
        }
    }

    /**
     * Closes a registration that created nothing, because its request was never sent or the provider refused it. It
     * changes no other resource. An unknown outcome must stay open instead, so that discovery can find a late webhook.
     */
    @Transactional
    public void cancelRegistration(long workspaceId, long connectionId, UUID operationId) {
        ProviderResourceOperationOwner reference = references
                .findByWorkspaceIdAndConnection_IdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElse(null);
        if (reference == null) return;
        coordination.lockIdentities(List.of(reference.getOperation().resource()));
        Objects.requireNonNull(entityManager).clear();
        references
                .findByWorkspaceIdAndConnection_IdAndOperation_Id(workspaceId, connectionId, operationId)
                .ifPresent(current -> {
                    references.delete(current);
                    operations.delete(current.getOperation());
                });
    }

    /**
     * Records the ownership of a webhook that the active connection already holds without one, as read back from the
     * provider. It changes no resource identity, so it starts no removal. It refuses a connection that changed since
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
        if (owner.getState() != ConnectionState.ACTIVE || !Objects.equals(owner.getVersion(), version)) return false;
        WebhookSet held = webhooks.of(owner);
        WebhookSet next = held.withOwnership(hook, ownershipHash);
        if (next.equals(held)) return false;
        webhooks.replace(owner, held, next);
        return true;
    }

    @Transactional
    public void recordDiscovered(UUID registrationId, List<Resource> discovered) {
        ProviderResourceOperation registration =
                operations.findById(registrationId).orElse(null);
        if (registration == null) return;
        var locks = new ArrayList<>(discovered);
        locks.add(registration.resource());
        coordination.lockIdentities(locks);
        Objects.requireNonNull(entityManager).clear();
        registration = operations.findById(registrationId).orElse(null);
        if (registration == null) return;
        for (ProviderResourceOperationOwner reference : references.findByOperation_Id(registrationId)) {
            connections.acquireLifecycleLock(reference.getConnection().getId(), reference.getWorkspaceId());
            for (Resource resource : discovered) cleanups.capture(reference.getConnection(), resource);
        }
        // An empty listing does not exclude a timed-out creation completing later.
        registration.transition(ProviderResourceOperation.State.AWAITING_CONFIRMATION, clock.instant());
    }

    /**
     * Drops the webhooks that an active connection no longer needs, and captures the removal of each one in the same
     * transaction. Like {@link #beginRegistration}, it changes only the connection that
     * the caller read, so a stale reconcile cannot drop a newer webhook.
     *
     * @throws ObjectOptimisticLockingFailureException when the connection or its webhooks changed, or it is not active
     */
    @Transactional
    public void releaseHooks(
            long workspaceId,
            long connectionId,
            long lifecycleGeneration,
            long credentialsGeneration,
            WebhookSet read,
            Predicate<WebhookSet.Hook> released) {
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        lockAsRead(owner, lifecycleGeneration, credentialsGeneration, read, List.of());
        requireProviderChanges();
        WebhookSet next = read.without(released);
        store(owner, read, next);
        cleanups.captureDisplaced(owner, read, next);
    }

    /** Stores fewer webhooks. A connection without webhooks no longer records how its deliveries failed. */
    private void store(Connection owner, WebhookSet held, WebhookSet next) {
        webhooks.replace(owner, held, next);
        if (next.hooks().isEmpty()) owner.endDeliveryProblems();
    }

    /**
     * Deletes the stored webhooks of a connection that disconnects without waiting for their removal, or that starts to
     * work again and registers new ones. The caller holds the lifecycle lock and has captured their removal.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetHooks(Connection owner) {
        store(owner, webhooks.of(owner), WebhookSet.NONE);
    }

    /**
     * Deletes the stored webhook whose removal is complete, so that a disconnected connection keeps only the webhooks that
     * still wait for theirs.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void clearCompletedHook(UUID operationId, Resource resource) {
        Set<Long> holders =
                resources.hookOwners(resource).stream().map(Connection::getId).collect(Collectors.toSet());
        for (var reference : references.findByOperation_Id(operationId).stream()
                .sorted(Comparator.comparing(ref -> ref.getConnection().getId()))
                .toList()) {
            Connection owner = reference.getConnection();
            connections.acquireLifecycleLock(owner.getId(), reference.getWorkspaceId());
            Objects.requireNonNull(entityManager).refresh(owner);
            if (owner.getState() == ConnectionState.ACTIVE || !holders.contains(owner.getId())) continue;
            WebhookSet held = webhooks.of(owner);
            WebhookSet next = held.without(hook -> resources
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
