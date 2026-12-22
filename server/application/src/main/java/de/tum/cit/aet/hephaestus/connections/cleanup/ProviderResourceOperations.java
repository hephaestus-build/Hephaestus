package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Identity coordination precedes connection locks, including when no fence row exists yet. */
@Service
public class ProviderResourceOperations {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final ObjectProvider<ProviderResourceAdapter> adapters;
    private final WorkspaceSummaryQuery workspaces;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceOperations(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ConnectionRepository connections,
            ConnectionResources resources,
            ObjectProvider<ProviderResourceAdapter> adapters,
            WorkspaceSummaryQuery workspaces,
            Clock clock) {
        this.operations = operations;
        this.references = references;
        this.connections = connections;
        this.resources = resources;
        this.adapters = adapters;
        this.workspaces = workspaces;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinate(Connection connection) {
        lockIdentities(connection);
    }

    void lockIdentities(Connection connection) {
        lockIdentities(resources.held(connection));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinate(List<Resource> resources) {
        lockIdentities(resources);
    }

    /**
     * As {@link #coordinate(List)}, for the end of a connection. The erasure of GitHub or GitLab data can lock the
     * workspace row, and a sync start locks that row before the connection. So every ending locks it first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinateEnding(long workspaceId, List<Resource> resources) {
        if (workspaces.findStateForUpdate(workspaceId).isEmpty()) {
            throw new EntityNotFoundException("Workspace", workspaceId);
        }
        lockIdentities(resources);
    }

    void lockIdentities(List<Resource> resources) {
        for (String identity :
                resources.stream().map(Resource::identity).distinct().sorted().toList()) {
            // A hash collision adds serialization; the full identity hash still decides equality in the table.
            operations.lockIdentity(identity);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptable(
            ConnectionTarget target, ConnectionConfig config, @Nullable CredentialBundle credential) {
        checkAdoption(target, config, credential);
    }

    void checkAdoption(ConnectionTarget target, ConnectionConfig config, @Nullable CredentialBundle credential) {
        List<Resource> targets = resources.withLessExact(resources.namedBy(target.kind(), config, credential));
        lockIdentities(targets);
        // A removal that its connection requested before its resources were captured has no removal row yet.
        boolean uncapturedRemoval =
                connections
                        .findByStateAndProviderResourceCleanupRequestedAtNotNull(ConnectionState.DISCONNECTED)
                        .stream()
                        .filter(owner -> !owner.providerOperationWasCaptured())
                        .flatMap(owner -> resources.namedBy(owner.toRef(), owner.getConfig(), null).stream())
                        .anyMatch(old -> targets.stream().anyMatch(candidate -> resources.overlaps(candidate, old)));
        if (uncapturedRemoval
                || targets.stream()
                        .anyMatch(resource -> operations
                                .findByIdentityHash(resource.identity())
                                .isPresent())) {
            throw pendingRemoval();
        }
    }

    private static ResponseStatusException pendingRemoval() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This provider resource is still pending removal. Use a fresh resource or ask an instance admin to review the removal.");
    }

    /**
     * Refuses webhooks that a removal still waits for, or that a disconnected connection holds whose removal is not
     * captured yet. The caller holds their identity locks.
     */
    void requireAdoptableHooks(Collection<Resource> created) {
        for (Resource hook : created) {
            boolean uncapturedRemoval = resources.hookOwners(hook).stream()
                    .filter(owner -> owner.getState() == ConnectionState.DISCONNECTED
                            && owner.getProviderResourceCleanupRequestedAt() != null)
                    .anyMatch(owner -> !owner.providerOperationWasCaptured());
            if (uncapturedRemoval
                    || operations.findByIdentityHash(hook.identity()).isPresent()) throw pendingRemoval();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCoordinated(List<Resource> acquired, List<Resource> current) {
        var coordinated = acquired.stream().map(Resource::identity).collect(Collectors.toSet());
        if (current.stream().anyMatch(resource -> !coordinated.contains(resource.identity())))
            throw new TransientDataAccessResourceException(
                    "The connection's provider identity changed during its update");
    }

    @Transactional
    public List<UUID> retryWithRestoredAuthorization(long workspaceId, long connectionId) {
        var targets = references.findByWorkspaceIdAndConnection_Id(workspaceId, connectionId).stream()
                .map(reference -> reference.getOperation().resource())
                .toList();
        lockIdentities(targets);
        Objects.requireNonNull(entityManager).clear();
        var pending = references.findByWorkspaceIdAndConnection_Id(workspaceId, connectionId).stream()
                .map(ProviderResourceOperationOwner::getOperation)
                .toList();
        if (pending.stream()
                .anyMatch(operation -> operation.getState() == ProviderResourceOperation.State.CHECKING
                        || operation.getState() == ProviderResourceOperation.State.DISPATCHING)) {
            // Keep the credential publication unfinished until the previous provider outcome is recorded.
            throw new TransientDataAccessResourceException("The provider operation is still in progress");
        }
        return pending.stream()
                .filter(operation -> operation.authorizationAvailable(clock.instant()))
                .map(ProviderResourceOperation::getId)
                .toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptableChange(Connection owner, ConnectionConfig next, @Nullable CredentialBundle credential) {
        var targets = new ArrayList<>(resources.held(owner));
        targets.addAll(resources.namedBy(owner.toRef(), next, credential));
        lockIdentities(resources.withLessExact(targets));
        checkAdoption(ConnectionTarget.of(owner.toRef()), next, credential);
    }

    public Optional<ProviderResourceAdapter> adapter(IntegrationKind kind) {
        return adapters.stream().filter(adapter -> adapter.kind() == kind).findFirst();
    }

    /**
     * Whether a resource of this connection at another address than {@code next} still waits for the end of its first
     * attempt, or an attempt runs now. Until then the connection must keep its old address and key: only they can remove
     * that resource, and a registration that is still running is recorded at the address that the connection has when it
     * returns. The caller holds the lifecycle lock of a disconnected connection, so no new registration can start.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstAttemptPendingElsewhere(Connection connection, ConnectionConfig next) {
        var address = next.sourceOrigin(connection.getKind());
        return references.findByWorkspaceIdAndConnection_Id(connection.getWorkspaceId(), connection.getId()).stream()
                .map(ProviderResourceOperationOwner::getOperation)
                .filter(operation ->
                        !ScmOrigin.of(operation.resource().origin()).equals(address))
                .anyMatch(operation -> !operation.firstAttemptEnded());
    }

    @Transactional(readOnly = true)
    public List<ProviderResourceOperation> forConnection(long workspaceId, long connectionId) {
        return references.findByWorkspaceIdAndConnection_Id(workspaceId, connectionId).stream()
                .map(ProviderResourceOperationOwner::getOperation)
                .toList();
    }
}
