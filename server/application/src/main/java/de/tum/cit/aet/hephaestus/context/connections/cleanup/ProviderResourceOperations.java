package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Identity coordination precedes connection locks, including when no fence row exists yet. */
@Service
public class ProviderResourceOperations {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ProviderResourceOwners owners;
    private final ObjectProvider<ProviderResourceAdapter> adapters;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceOperations(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ProviderResourceOwners owners,
            ObjectProvider<ProviderResourceAdapter> adapters,
            ApplicationEventPublisher events,
            Clock clock) {
        this.operations = operations;
        this.references = references;
        this.owners = owners;
        this.adapters = adapters;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinate(List<ProviderResource> resources) {
        lockIdentities(resources);
    }

    void lockIdentities(List<ProviderResource> resources) {
        for (String identity : resources.stream()
                .map(ProviderResource::identity)
                .distinct()
                .sorted()
                .toList()) {
            // A hash collision adds serialization; the full identity hash still decides equality in the table.
            operations.lockIdentity(identity);
        }
    }

    /** Whether a removal or a registration of one of these is not finished. The caller holds their identity locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isPending(Collection<ProviderResource> resources) {
        return resources.stream()
                .anyMatch(resource ->
                        operations.findByIdentityHash(resource.identity()).isPresent());
    }

    /** Refuses a call to a provider while a database migration runs or waits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoMigration() {
        if (!operations.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
    }

    /**
     * Records the intent to create a webhook. The caller holds the identity lock of {@code registration} and must finish
     * this transaction before it sends the creation request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID register(RequestingConnection connection, ProviderResource registration) {
        if (registration.type() != ProviderResource.ResourceType.REGISTRATION) {
            throw new IllegalArgumentException("A registration requires an ownership marker");
        }
        ProviderResourceOperation operation =
                operations.save(new ProviderResourceOperation(registration, clock.instant()));
        references.save(new ProviderResourceOperationOwner(connection, operation));
        events.publishEvent(new ProviderResourceCleanupRequested(operation.getId()));
        return operation.getId();
    }

    /** What the registrations name, whichever connection requested them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ProviderResource> resourcesOf(Collection<UUID> registrations) {
        return operations.findAllById(registrations).stream()
                .map(ProviderResourceOperation::resource)
                .toList();
    }

    /**
     * What the unfinished removals and registrations of a connection name. It loads no operation, so a caller that then
     * waits for the identity locks reads the state of each operation as it is after the wait.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ProviderResource> resourcesOf(long workspaceId, long connectionId) {
        return references.readResources(workspaceId, connectionId);
    }

    /**
     * A registration as its connection requested it.
     *
     * @param waitsForResult whether nothing has read its result yet, not even discovery
     */
    public record Registration(ProviderResource resource, RequestingConnection requestedBy, boolean waitsForResult) {}

    /** The registration as this connection requested it, or empty when it did not or when it was closed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Registration> registration(long workspaceId, long connectionId, UUID id) {
        return requestedBy(workspaceId, connectionId, id)
                .map(reference -> new Registration(
                        reference.getOperation().resource(),
                        reference.requestedBy(),
                        reference.getOperation().getState() == ProviderResourceOperationState.REGISTERING));
    }

    private Optional<ProviderResourceOperationOwner> requestedBy(long workspaceId, long connectionId, UUID id) {
        return references.findByWorkspaceIdAndConnectionIdAndOperation_Id(workspaceId, connectionId, id);
    }

    /** Closes registrations whose result is known. The caller holds their identity locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void close(Collection<UUID> registrations) {
        delete(registrations);
    }

    private void delete(Collection<UUID> registrations) {
        registrations.forEach(owners::delete);
        operations.deleteAll(operations.findAllById(registrations));
    }

    /**
     * Closes a registration that created nothing, because its request was never sent or the provider refused it. It
     * changes no other resource. An unknown outcome must stay open instead, so that discovery can find a late webhook.
     */
    @Transactional
    public void cancelRegistration(long workspaceId, long connectionId, UUID id) {
        ProviderResourceOperationOwner reference =
                requestedBy(workspaceId, connectionId, id).orElse(null);
        if (reference == null) return;
        lockIdentities(List.of(reference.getOperation().resource()));
        Objects.requireNonNull(entityManager).clear();
        if (requestedBy(workspaceId, connectionId, id).isPresent()) delete(List.of(id));
    }

    /** Starts the removals and registrations of a connection that wait for a credential, now that it has another one. */
    @Transactional
    public void retryWithRestoredAuthorization(long workspaceId, long connectionId) {
        var targets = references.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(reference -> reference.getOperation().resource())
                .toList();
        lockIdentities(targets);
        Objects.requireNonNull(entityManager).clear();
        var pending = references.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(ProviderResourceOperationOwner::getOperation)
                .toList();
        if (pending.stream()
                .anyMatch(operation -> operation.getState() == ProviderResourceOperationState.CHECKING
                        || operation.getState() == ProviderResourceOperationState.DISPATCHING)) {
            // Keep the credential publication unfinished until the previous provider outcome is recorded.
            throw new TransientDataAccessResourceException("The provider operation is still in progress");
        }
        pending.stream()
                .filter(operation -> operation.authorizationAvailable(clock.instant()))
                .forEach(operation -> events.publishEvent(new ProviderResourceCleanupRequested(operation.getId())));
    }

    Optional<ProviderResourceAdapter> adapter(IntegrationKind kind) {
        return adapters.stream().filter(adapter -> adapter.kind().equals(kind)).findFirst();
    }

    /**
     * Whether a resource of this connection at another address than {@code address} still waits for the end of its first
     * attempt, or an attempt runs now.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstAttemptPendingElsewhere(long workspaceId, long connectionId, Optional<String> address) {
        return ofConnection(workspaceId, connectionId).stream()
                .filter(operation ->
                        !ScmOrigin.of(operation.resource().origin()).equals(address))
                .anyMatch(operation -> !operation.firstAttemptEnded());
    }

    /** Whether {@code resource} is a token that only its owner could make again. */
    boolean isPastedToken(ProviderResource resource) {
        return adapter(resource.kind())
                .filter(adapter -> adapter.isPastedToken(resource))
                .isPresent();
    }

    /**
     * Whether Hephaestus still tries to remove a webhook of one of these connections with their token. A webhook that waits
     * for authorization or for a person does not count: the token could not remove it, or nothing tries again.
     */
    boolean webhooksPending(Collection<WorkspaceConnectionRef> connections) {
        return ofConnections(connections).stream()
                .filter(operation -> !isPastedToken(operation.resource()))
                .anyMatch(operation -> operation.getState() != ProviderResourceOperationState.NEEDS_AUTHORIZATION
                        && operation.getState() != ProviderResourceOperationState.CONFIRMATION_REQUIRED);
    }

    /**
     * Starts the revocation of the tokens that waited for the last webhook of these connections. It runs in the
     * transaction of its caller, so the wake commits with the end of that webhook.
     */
    void wakeTokens(Collection<WorkspaceConnectionRef> connections) {
        if (webhooksPending(connections)) return;
        ofConnections(connections).stream()
                .filter(operation -> isPastedToken(operation.resource()))
                .forEach(operation -> events.publishEvent(new ProviderResourceCleanupRequested(operation.getId())));
    }

    /** How far a removal is. The epoch tells two attempts apart that end in the same state. */
    public record Progress(UUID id, ProviderResourceOperationState state, long epoch, boolean running) {}

    /** The open removals and registrations of a connection. A pasted token comes last, because the others need it. */
    @Transactional(readOnly = true)
    public List<Progress> progressOf(long workspaceId, long connectionId) {
        return ofConnection(workspaceId, connectionId).stream()
                .sorted(Comparator.comparing(
                                (ProviderResourceOperation operation) -> isPastedToken(operation.resource()))
                        .thenComparing(ProviderResourceOperation::getId))
                .map(operation -> new Progress(
                        operation.getId(), operation.getState(), operation.getAttemptEpoch(), operation.isRunning()))
                .toList();
    }

    private List<ProviderResourceOperation> ofConnection(long workspaceId, long connectionId) {
        return references.findOperations(workspaceId, connectionId);
    }

    /** What these connections of any workspace of the organization still have open. */
    private List<ProviderResourceOperation> ofConnections(Collection<WorkspaceConnectionRef> connections) {
        var found = new ArrayList<ProviderResourceOperation>();
        owners.in(
                connections.stream().map(WorkspaceConnectionRef::workspaceId).toList(),
                workspace -> connections.stream()
                        .filter(connection -> connection.workspaceId() == workspace)
                        .forEach(connection -> found.addAll(ofConnection(workspace, connection.connectionId()))));
        return found;
    }
}
