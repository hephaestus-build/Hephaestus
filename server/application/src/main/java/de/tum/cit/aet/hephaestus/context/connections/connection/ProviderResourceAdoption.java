package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Whether a connection may hold a provider resource. It refuses one whose removal is not finished. Identity
 * coordination precedes connection locks, including when no removal exists yet.
 */
@Service
@RequiredArgsConstructor
public class ProviderResourceAdoption {
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final ProviderResourceOperations operations;
    private final WorkspaceSummaryQuery workspaces;

    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinate(Connection connection) {
        operations.coordinate(resources.held(connection));
    }

    /**
     * Takes the identity locks for the end of a connection. The erasure of GitHub or GitLab data can lock the workspace
     * row, and a sync start locks that row before the connection. So every ending locks it first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinateEnding(long workspaceId, List<ProviderResource> resources) {
        if (workspaces.findStateForUpdate(workspaceId).isEmpty()) {
            throw new EntityNotFoundException("Workspace", workspaceId);
        }
        operations.coordinate(resources);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCoordinated(List<ProviderResource> acquired, List<ProviderResource> current) {
        var coordinated = acquired.stream().map(ProviderResource::identity).collect(Collectors.toSet());
        if (current.stream().anyMatch(resource -> !coordinated.contains(resource.identity())))
            throw new TransientDataAccessResourceException(
                    "The connection's provider identity changed during its update");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptable(
            ConnectionTarget target, ConnectionConfig config, @Nullable CredentialBundle credential) {
        requireNoRemoval(target.kind(), resources.withLessExact(resources.namedBy(target.kind(), config, credential)));
    }

    /** @param kind the tool of {@code targets}. A connection of another tool holds none of them. */
    private void requireNoRemoval(IntegrationKind kind, List<ProviderResource> targets) {
        operations.coordinate(targets);
        // A removal that its connection requested before its resources were captured has no removal row yet.
        boolean uncapturedRemoval = connections
                .findByKindAndStateAndProviderResourceCleanupRequestedAtNotNull(kind, ConnectionState.DISCONNECTED)
                .stream()
                .filter(owner -> !owner.providerOperationWasCaptured())
                .flatMap(owner -> resources.namedBy(owner.toRef(), owner.getConfig(), null).stream())
                .anyMatch(old -> targets.stream().anyMatch(candidate -> resources.overlaps(candidate, old)));
        if (uncapturedRemoval || operations.isPending(targets)) throw pendingRemoval();
    }

    /**
     * As {@link #requireAdoptable}, for a connection that exists. It also waits for each removal of that connection, so
     * that none starts while its address and its credential change.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptableChange(Connection owner, ConnectionConfig next, @Nullable CredentialBundle credential) {
        var targets = new ArrayList<>(resources.held(owner));
        targets.addAll(resources.namedBy(owner.toRef(), next, credential));
        targets.addAll(operations.resourcesOf(owner.getWorkspaceId(), owner.getId()));
        operations.coordinate(resources.withLessExact(targets));
        requireNoRemoval(owner.getKind(), resources.withLessExact(resources.namedBy(owner.toRef(), next, credential)));
    }

    /**
     * Refuses webhooks that a removal still waits for, or that a disconnected connection holds whose removal is not
     * captured yet. The caller holds their identity locks.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptableHooks(Collection<ProviderResource> created) {
        boolean uncapturedRemoval = created.stream()
                .flatMap(hook -> resources.hookOwners(hook).stream())
                .filter(owner -> owner.getState() == ConnectionState.DISCONNECTED
                        && owner.getProviderResourceCleanupRequestedAt() != null)
                .anyMatch(owner -> !owner.providerOperationWasCaptured());
        if (uncapturedRemoval || operations.isPending(created)) throw pendingRemoval();
    }

    /**
     * Whether a resource of this connection at another address than that of {@code next} still waits for the end of its
     * first attempt, or an attempt runs now. Until then the connection must keep its old address and key: only they can
     * remove that resource, and a registration that is still running is recorded at the address that the connection has
     * when it returns. The caller holds the lifecycle lock of a disconnected connection, so no new registration can
     * start.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstAttemptPendingElsewhere(Connection connection, ConnectionConfig next) {
        return operations.firstAttemptPendingElsewhere(
                connection.getWorkspaceId(), connection.getId(), next.sourceOrigin(connection.getKind()));
    }

    private static ResponseStatusException pendingRemoval() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This provider resource is still pending removal. Use a fresh resource or ask an instance admin to review the removal.");
    }
}
