package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations.Registration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The webhooks of a connection at its provider: their registration, ownership and release, and the removal of what a
 * disconnect or new credentials leave. {@link ProviderResourceAdoption} says what a connection may hold.
 */
@Service
@RequiredArgsConstructor
public class ProviderResourceRegistrations {
    private final ConnectionRepository connections;
    private final ConnectionWebhooks webhooks;
    private final ConnectionResources resources;
    private final ProviderResourceAdoption adoption;
    private final ProviderResourceOperations operations;
    private final ConnectionCleanupRequests cleanups;
    private final InstanceWebhooks providerChanges;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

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
        adoption.requireAdoptableChange(current, config, credential);
        connections.acquireLifecycleLock(current.getId(), current.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(current);
        if (current.getLifecycleGeneration() != expectedGeneration
                || !Objects.equals(current.getVersion(), expectedVersion)) {
            throw new IllegalStateException("This connection request was superseded. Start a new connection.");
        }
        boolean pendingRemoval = current.getState() == ConnectionState.DISCONNECTED
                && current.getProviderResourceCleanupRequestedAt() != null;
        if (pendingRemoval && !current.providerOperationWasCaptured()) {
            cleanups.request(current);
        }
        return current;
    }

    /** Called before state/config/credentials are cleared, in the transaction that disconnects. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRemoval(Connection connection) {
        cleanups.request(connection);
    }

    /** Refuses a call to a provider while a database migration runs or waits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoMigration() {
        operations.requireNoMigration();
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
            ProviderResource registration) {
        // A registration writes to the provider across transactions, so none starts during a migration.
        operations.requireNoMigration();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        lockAsRead(owner, lifecycleGeneration, credentialsGeneration, read, List.of(registration));
        requireProviderChanges();
        return operations.register(ConnectionCleanupRequests.requesting(owner), registration);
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
            List<ProviderResource> additional) {
        long connectionId = Objects.requireNonNull(owner.getId());
        var locks = new ArrayList<>(resources.hookResources(owner.getKind(), owner.getConfig(), read));
        locks.addAll(additional);
        operations.coordinate(locks);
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
            long workspaceId,
            long connectionId,
            UUID operationId,
            ProviderResource created,
            UnaryOperator<WebhookSet> update) {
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
            long workspaceId,
            long connectionId,
            Map<UUID, ProviderResource> created,
            UnaryOperator<WebhookSet> update) {
        return settle(workspaceId, connectionId, created, update);
    }

    /** Closes a registration that will not be adopted and captures the removal of {@code created}, the webhook it made. */
    @Transactional
    public void discardRegistration(long workspaceId, long connectionId, UUID operationId, ProviderResource created) {
        settle(workspaceId, connectionId, Map.of(operationId, created), null);
    }

    /** Closes registrations whose created webhooks are known. Without {@code update}, none is adopted. */
    private boolean settle(
            long workspaceId,
            long connectionId,
            Map<UUID, ProviderResource> created,
            @Nullable UnaryOperator<WebhookSet> update) {
        var locks = new ArrayList<>(created.values());
        locks.addAll(operations.resourcesOf(created.keySet()));
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .ifPresent(connection -> locks.addAll(resources.held(connection)));
        operations.coordinate(locks);
        connections.findAndLockLifecycleConnection(connectionId, workspaceId);
        // Discovery, a disconnect or an erasure can have changed any of these before the locks were taken.
        Objects.requireNonNull(entityManager).clear();
        Connection owner =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        List<Registration> requested = new ArrayList<>();
        created.forEach((operationId, hook) -> operations
                .registration(workspaceId, connectionId, operationId)
                .ifPresent(registration -> {
                    requireCreatedBy(registration.resource(), hook);
                    requested.add(registration);
                }));
        boolean adopted = false;
        if (update != null
                && owner != null
                && requested.size() == created.size()
                && stillRequestedBy(owner, requested)) {
            adopt(owner, created.values(), update);
            adopted = true;
        } else {
            created.values().forEach(late -> cleanups.request(owner, late));
        }
        operations.close(created.keySet());
        return adopted;
    }

    private void adopt(Connection owner, Collection<ProviderResource> created, UnaryOperator<WebhookSet> update) {
        WebhookSet held = webhooks.of(owner);
        WebhookSet next = update.apply(held);
        if (!resources.hookResources(owner.getKind(), owner.getConfig(), next).containsAll(created)) {
            throw new IllegalArgumentException("An adoption must store every webhook that its registrations created");
        }
        adoption.requireAdoptableHooks(created);
        webhooks.replace(owner, held, next);
        if (!Objects.equals(held.registration(), next.registration())) owner.endDeliveryProblems();
        cleanups.requestDisplaced(owner, held, next);
    }

    private static boolean stillRequestedBy(Connection owner, List<Registration> requested) {
        var now = ConnectionCleanupRequests.requesting(owner);
        return owner.getState() == ConnectionState.ACTIVE
                && requested.stream()
                        .allMatch(registration -> registration.waitsForResult()
                                && registration.requestedBy().equals(now));
    }

    /** A created webhook keeps the origin, parent and ownership of its registration, whatever the connection is now. */
    private static void requireCreatedBy(ProviderResource registration, ProviderResource created) {
        if (!registration.kind().equals(created.kind())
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
    public void cancelRegistration(long workspaceId, long connectionId, UUID operationId) {
        operations.cancelRegistration(workspaceId, connectionId, operationId);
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
        adoption.coordinate(owner);
        connections.acquireLifecycleLock(connectionId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(owner);
        if (owner.getState() != ConnectionState.ACTIVE || !Objects.equals(owner.getVersion(), version)) return false;
        WebhookSet held = webhooks.of(owner);
        WebhookSet next = held.withOwnership(hook, ownershipHash);
        if (next.equals(held)) return false;
        webhooks.replace(owner, held, next);
        return true;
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
        cleanups.requestDisplaced(owner, read, next);
    }

    /** Stores fewer webhooks. A connection without webhooks no longer records how its deliveries failed. */
    private void store(Connection owner, WebhookSet held, WebhookSet next) {
        webhooks.replace(owner, held, next);
        if (next.hooks().isEmpty()) owner.endDeliveryProblems();
    }

    /**
     * Deletes the stored webhooks of a connection that disconnects, or that starts to work again and registers new ones,
     * and the wait until a check asks about them again. The caller holds the lifecycle lock and has requested the removal
     * of the webhooks, which needs no stored webhook.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetHooks(Connection owner) {
        store(owner, webhooks.of(owner), WebhookSet.NONE);
        webhooks.endWait(owner.getWorkspaceId(), owner.getId());
    }

    /** Asked after the wait for the locks, so a hold that commits meanwhile stops the change. */
    public void requireProviderChanges() {
        if (!providerChanges.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
    }
}
