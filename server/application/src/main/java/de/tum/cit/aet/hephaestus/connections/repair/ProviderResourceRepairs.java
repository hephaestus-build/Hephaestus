package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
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
public class ProviderResourceRepairs {
    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final ObjectProvider<ProviderResourceAdapter> adapters;
    private final WorkspaceSummaryQuery workspaces;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRepairs(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ConnectionResources resources,
            ObjectProvider<ProviderResourceAdapter> adapters,
            WorkspaceSummaryQuery workspaces,
            Clock clock) {
        this.repairs = repairs;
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
            repairs.lockIdentity(identity);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptable(
            ConnectionTarget target, ConnectionConfig config, @Nullable CredentialBundle credential) {
        checkAdoption(target, config, credential);
    }

    void checkAdoption(ConnectionTarget target, ConnectionConfig config, @Nullable CredentialBundle credential) {
        checkAdoption(target, config, credential, null);
    }

    private void checkAdoption(
            ConnectionTarget target,
            ConnectionConfig config,
            @Nullable CredentialBundle credential,
            @Nullable UUID exchangeAttempt) {
        List<Resource> targets =
                resources.withLessExact(resources.namedBy(target.kind(), target.instanceKey(), config, credential));
        lockIdentities(targets);
        // A removal that its connection requested before its resources were captured has no repair row yet.
        boolean uncapturedRemoval =
                connections.findByStateAndProviderTeardownRequestedAtNotNull(IntegrationState.UNINSTALLED).stream()
                        .filter(owner -> !owner.providerRepairWasCaptured())
                        .flatMap(owner -> resources.namedBy(owner.toRef(), owner.getConfig(), null).stream())
                        .anyMatch(old -> targets.stream().anyMatch(candidate -> resources.overlaps(candidate, old)));

        boolean pendingExchange = resources
                .authorizedBot(config)
                .filter(bot -> !alreadyHoldsTeam(target, bot))
                .filter(bot -> repairs.hasUnresolvedSlackExchange(
                        ProviderResourceAdapter.ResourceType.OAUTH_EXCHANGE,
                        bot.teamId(),
                        bot.botUserId() == null ? "*" : bot.botUserId(),
                        bot.tokenFingerprint() == null ? "" : bot.tokenFingerprint(),
                        exchangeAttempt))
                .isPresent();
        if (uncapturedRemoval
                || pendingExchange
                || targets.stream()
                        .anyMatch(resource ->
                                repairs.findByIdentityHash(resource.identity()).isPresent())) {
            throw pendingRemoval();
        }
    }

    private static ResponseStatusException pendingRemoval() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This provider resource is still pending removal. Use a fresh resource or ask an instance admin to review the removal.");
    }

    /**
     * Refuses hooks that a removal still waits for, or that a disconnected connection holds whose removal is not
     * captured yet. The caller holds their identity locks.
     */
    void requireAdoptableHooks(Collection<Resource> created) {
        for (Resource hook : created) {
            boolean uncapturedRemoval = resources.hookOwners(hook).stream()
                    .filter(owner -> owner.getState() == IntegrationState.UNINSTALLED
                            && owner.getProviderTeardownRequestedAt() != null)
                    .anyMatch(owner -> !owner.providerRepairWasCaptured());
            if (uncapturedRemoval || repairs.findByIdentityHash(hook.identity()).isPresent()) throw pendingRemoval();
        }
    }

    private boolean alreadyHoldsTeam(ConnectionTarget target, HeldResources.AuthorizedBot next) {
        if (target.connectionId() == null) return false;
        // Exchange intent cannot revoke anything. It must not stop the existing team holder from reauthorizing.
        return connections
                .findByIdAndWorkspaceId(target.connectionId(), target.workspaceId())
                .filter(owner -> owner.getState() == IntegrationState.ACTIVE)
                .flatMap(owner -> resources.authorizedBot(owner.getConfig()))
                .filter(current -> Objects.equals(current.teamId(), next.teamId()))
                .isPresent();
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
                .map(reference -> reference.getRepair().resource())
                .toList();
        lockIdentities(targets);
        Objects.requireNonNull(entityManager).clear();
        var pending = references.findByWorkspaceIdAndConnection_Id(workspaceId, connectionId).stream()
                .map(ConnectionProviderRepair::getRepair)
                .filter(repair -> repair.resource().type() != ProviderResourceAdapter.ResourceType.OAUTH_EXCHANGE)
                .toList();
        if (pending.stream()
                .anyMatch(repair -> repair.getState() == ProviderResourceRepair.State.CHECKING
                        || repair.getState() == ProviderResourceRepair.State.DISPATCHING)) {
            // Keep the credential publication unfinished until the previous provider outcome is recorded.
            throw new TransientDataAccessResourceException("The provider operation is still in progress");
        }
        return pending.stream()
                .filter(repair -> repair.authorizationAvailable(clock.instant()))
                .map(ProviderResourceRepair::getId)
                .toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAdoptableChange(Connection owner, ConnectionConfig next, @Nullable CredentialBundle credential) {
        lockAdoptableChange(owner, next, credential);
    }

    private void lockAdoptableChange(Connection owner, ConnectionConfig next, @Nullable CredentialBundle credential) {
        lockAdoptableChange(owner, next, credential, null);
    }

    void lockAdoptableChange(
            Connection owner,
            ConnectionConfig next,
            @Nullable CredentialBundle credential,
            @Nullable UUID exchangeAttempt) {
        var targets = new ArrayList<>(resources.held(owner));
        targets.addAll(resources.namedBy(owner.toRef(), next, credential));
        if (exchangeAttempt != null) {
            var attempt = repairs.findById(exchangeAttempt).orElseThrow();
            // The exchange of a first connection has no owner. One with an owner completes only that connection.
            boolean ownedElsewhere = references.findByRepair_Id(exchangeAttempt).stream()
                    .anyMatch(reference ->
                            !Objects.equals(reference.getConnection().getId(), owner.getId()));
            if (ownedElsewhere
                    || resources
                            .authorizedBot(next)
                            .filter(attempt::matchesOAuthIdentity)
                            .isEmpty()) {
                throw new IllegalStateException("The authorization result does not match its exchange attempt");
            }
            targets.add(attempt.resource());
        }
        lockIdentities(resources.withLessExact(targets));
        checkAdoption(ConnectionTarget.of(owner.toRef()), next, credential, exchangeAttempt);
    }

    public Optional<ProviderResourceAdapter> adapter(IntegrationKind kind) {
        return adapters.stream().filter(adapter -> adapter.kind() == kind).findFirst();
    }

    @Transactional(readOnly = true)
    public List<ProviderResourceRepair> forConnection(long workspaceId, long connectionId) {
        return references.findByWorkspaceIdAndConnection_Id(workspaceId, connectionId).stream()
                .map(ConnectionProviderRepair::getRepair)
                .toList();
    }
}
