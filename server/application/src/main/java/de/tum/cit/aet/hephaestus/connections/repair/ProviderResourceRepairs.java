package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
    private final ConnectionHooks hooks;
    private final CredentialReader credentials;
    private final ObjectProvider<ProviderResourceAdapter> adapters;
    private final Map<IntegrationKind, HeldResources> held;
    private final WorkspaceSummaryQuery workspaces;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRepairs(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ConnectionHooks hooks,
            CredentialReader credentials,
            ObjectProvider<ProviderResourceAdapter> adapters,
            List<HeldResources> held,
            WorkspaceSummaryQuery workspaces,
            Clock clock) {
        this.repairs = repairs;
        this.references = references;
        this.connections = connections;
        this.hooks = hooks;
        this.credentials = credentials;
        this.adapters = adapters;
        this.workspaces = workspaces;
        this.clock = clock;
        this.held = held.stream().collect(Collectors.toUnmodifiableMap(HeldResources::kind, Function.identity()));
        // The start fails, because a removal without an answer could reach what a live connection uses.
        Set<IntegrationKind> unanswered = EnumSet.allOf(IntegrationKind.class);
        unanswered.removeAll(this.held.keySet());
        if (!unanswered.isEmpty())
            throw new IllegalStateException(
                    "No bean says what these connections hold at their provider: " + unanswered);
    }

    HeldResources held(IntegrationKind kind) {
        return Objects.requireNonNull(held.get(kind));
    }

    public List<Resource> resources(
            IntegrationRef ref, ConnectionConfig config, @Nullable CredentialBundle credential) {
        return resources(ref.kind(), ref.instanceKey(), config, credential);
    }

    private List<Resource> resources(
            IntegrationKind kind,
            @Nullable String instanceKey,
            ConnectionConfig config,
            @Nullable CredentialBundle credential) {
        return held(kind).of(instanceKey, config, credential).stream()
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    /** The resources of a connection's hooks. */
    List<Resource> hookResources(IntegrationKind kind, ConnectionConfig config, HookSet set) {
        return set.hooks().stream()
                .map(hook -> hookResource(kind, config, set, hook))
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    Resource hookResource(IntegrationKind kind, ConnectionConfig config, HookSet set, HookSet.Hook hook) {
        return held(kind).hook(config, set, hook);
    }

    /** Everything that the connection holds at its provider: what its settings and credential name, and its hooks. */
    @Transactional(readOnly = true)
    public List<Resource> held(Connection connection) {
        return heldBy(connection, retainedCredential(connection));
    }

    @Transactional(readOnly = true)
    public List<Resource> held(Connection connection, @Nullable CredentialBundle credential) {
        return heldBy(connection, credential);
    }

    private List<Resource> heldBy(Connection connection, @Nullable CredentialBundle credential) {
        return Stream.concat(
                        resources(connection.toRef(), connection.getConfig(), credential).stream(),
                        hookResources(connection.getKind(), connection.getConfig(), hooks.of(connection)).stream())
                .toList();
    }

    /** The connections in any state and workspace that hold {@code hook}. */
    List<Connection> hookOwners(Resource hook) {
        return hook.type().hookTarget().stream()
                .flatMap(target -> hooks.holders(target, hook.resourceId()).stream())
                .flatMap(holder ->
                        connections.findByIdAndWorkspaceId(holder.connectionId(), holder.workspaceId()).stream()
                                .filter(owner -> owner.getKind() == hook.kind())
                                .filter(owner -> hookResource(
                                                owner.getKind(), owner.getConfig(), HookSet.NONE, holder.hook())
                                        .identity()
                                        .equals(hook.identity())))
                .toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void coordinate(Connection connection) {
        lockIdentities(connection);
    }

    void lockIdentities(Connection connection) {
        lockIdentities(heldBy(connection, retainedCredential(connection)));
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
        List<Resource> targets = withLessExact(resources(target.kind(), target.instanceKey(), config, credential));
        lockIdentities(targets);
        // A removal that its connection requested before its resources were captured has no repair row yet.
        boolean uncapturedRemoval =
                connections.findByStateAndProviderTeardownRequestedAtNotNull(IntegrationState.UNINSTALLED).stream()
                        .filter(owner -> !owner.providerRepairWasCaptured())
                        .flatMap(owner -> resources(owner.toRef(), owner.getConfig(), null).stream())
                        .anyMatch(old -> targets.stream().anyMatch(candidate -> overlaps(candidate, old)));

        boolean pendingExchange = config instanceof ConnectionConfig.SlackConfig slack
                && slack.teamId() != null
                && !alreadyHoldsSlackTeam(target, slack)
                && repairs.hasUnresolvedSlackExchange(
                        ProviderResourceAdapter.ResourceType.OAUTH_EXCHANGE,
                        slack.teamId(),
                        slack.botUserId() == null ? "*" : slack.botUserId(),
                        slack.botTokenFingerprint() == null ? "" : slack.botTokenFingerprint(),
                        exchangeAttempt);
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
            boolean uncapturedRemoval = hookOwners(hook).stream()
                    .filter(owner -> owner.getState() == IntegrationState.UNINSTALLED
                            && owner.getProviderTeardownRequestedAt() != null)
                    .anyMatch(owner -> !owner.providerRepairWasCaptured());
            if (uncapturedRemoval || repairs.findByIdentityHash(hook.identity()).isPresent()) throw pendingRemoval();
        }
    }

    private boolean alreadyHoldsSlackTeam(ConnectionTarget target, ConnectionConfig.SlackConfig next) {
        if (target.connectionId() == null) return false;
        // Exchange intent cannot revoke anything. It must not stop the existing team holder from reauthorizing.
        return connections
                .findByIdAndWorkspaceId(target.connectionId(), target.workspaceId())
                .filter(owner -> owner.getState() == IntegrationState.ACTIVE)
                .map(Connection::getConfig)
                .filter(config -> config instanceof ConnectionConfig.SlackConfig)
                .map(config -> (ConnectionConfig.SlackConfig) config)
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

    private List<Resource> withLessExact(List<Resource> resources) {
        var identities = new ArrayList<>(resources);
        for (Resource resource : resources)
            identities.addAll(held(resource.kind()).lessExact(resource));
        return identities;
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
        var targets = new ArrayList<>(heldBy(owner, retainedCredential(owner)));
        targets.addAll(resources(owner.toRef(), next, credential));
        if (exchangeAttempt != null) {
            var attempt = repairs.findById(exchangeAttempt).orElseThrow();
            // The exchange of a first connection has no owner. One with an owner completes only that connection.
            boolean ownedElsewhere = references.findByRepair_Id(exchangeAttempt).stream()
                    .anyMatch(reference ->
                            !Objects.equals(reference.getConnection().getId(), owner.getId()));
            if (ownedElsewhere
                    || !(next instanceof ConnectionConfig.SlackConfig slack)
                    || !attempt.matchesOAuthIdentity(slack)) {
                throw new IllegalStateException("The authorization result does not match its exchange attempt");
            }
            targets.add(attempt.resource());
        }
        lockIdentities(withLessExact(targets));
        checkAdoption(ConnectionTarget.of(owner.toRef()), next, credential, exchangeAttempt);
    }

    /** Whether a removal of {@code target} can take {@code owned} away. */
    boolean overlaps(Resource owned, Resource target) {
        return owned.identity().equals(target.identity())
                || (owned.kind() == target.kind() && held(owned.kind()).overlaps(owned, target));
    }

    /** What the connection of {@code owner} holds now, except what only its credential names. */
    @Transactional(readOnly = true)
    public List<Resource> current(IntegrationKind kind, ConnectionProviderRepairRepository.OwnerRow owner) {
        var set = owner.config().holdsHooks() ? hooks.find(owner.workspaceId(), owner.connectionId()) : HookSet.NONE;
        return Stream.concat(
                        resources(kind, owner.instanceKey(), owner.config(), null).stream(),
                        hookResources(kind, owner.config(), set).stream())
                .toList();
    }

    /** Whether {@code current}, what an active connection holds, replaces {@code old}. */
    public boolean replaces(List<Resource> current, Resource old) {
        if (old.type() == ProviderResourceAdapter.ResourceType.REGISTRATION) {
            return old.ownershipHash() != null
                    && current.stream()
                            .anyMatch(resource -> resource.ownershipHash() != null
                                    && !resource.ownershipHash().equals(old.ownershipHash()));
        }
        // A project hook is replaced only by a hook on the same project.
        return current.stream()
                        .anyMatch(resource -> resource.type() == old.type()
                                && (old.type() != ProviderResourceAdapter.ResourceType.PROJECT_HOOK
                                        || resource.parentId().equals(old.parentId())))
                && current.stream().noneMatch(resource -> overlaps(resource, old));
    }

    public @Nullable CredentialBundle retainedCredential(Connection connection) {
        try {
            return credentials.retainedForTeardown(connection).orElse(null);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return null;
        }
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
