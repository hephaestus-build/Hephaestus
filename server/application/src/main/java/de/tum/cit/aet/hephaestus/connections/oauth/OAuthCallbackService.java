package de.tum.cit.aet.hephaestus.connections.oauth;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.OAuthExchangeRepair;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthStateService.StateBinding;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityNotFoundException;
import java.io.Serial;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Application-layer facade for the OAuth callback flow. Owns all repository access so
 * the {@link OAuthCallbackController} stays a thin HTTP adapter — required by the
 * {@code ArchitectureTest.controllersDoNotAccessRepositories} rule and the
 * {@code CodeQualityTest.controllersAreThin} 5-param ceiling.
 *
 * <p>This is intentionally a separate type from {@link ConnectionService}: that one
 * owns the state-machine + audit invariants and has many callers (credential
 * providers, lifecycle webhooks, purge contributor). This service owns the
 * OAuth-finalization-specific orchestration: find or create the Connection of the verified provider
 * instance, stamp its instance_key + display_name, persist credentials placeholder, and activate it.
 */
@Service
public class OAuthCallbackService {

    private static final Logger log = LoggerFactory.getLogger(OAuthCallbackService.class);

    /**
     * The kinds whose instance one workspace holds at a time: the states in which a connection holds it, the unique
     * index that settles a race the check here cannot, and the words that name it to the person connecting.
     */
    private record ExclusiveInstance(Set<IntegrationState> holdingStates, String index, String noun, String provider) {}

    private static final Map<IntegrationKind, ExclusiveInstance> EXCLUSIVE_INSTANCES = Map.of(
            IntegrationKind.SLACK,
            new ExclusiveInstance(
                    Set.of(IntegrationState.ACTIVE),
                    "uq_connection_one_active_slack_per_team",
                    "Slack workspace",
                    "Slack"),
            IntegrationKind.GITHUB,
            new ExclusiveInstance(
                    EnumSet.complementOf(EnumSet.of(IntegrationState.UNINSTALLED)),
                    "uq_connection_one_github_installation",
                    "GitHub App installation",
                    "GitHub"));

    /** The unique indexes that allow a workspace one active connection. */
    private static final Set<String> ONE_FOR_EACH_WORKSPACE = Set.of(
            "uq_connection_one_active_scm_per_workspace",
            "uq_connection_one_active_slack_per_workspace",
            "uq_connection");

    private final ConnectionRepository connectionRepository;
    private final ConnectionService connectionService;
    private final ProviderResourceRegistrations registrations;
    private final OAuthExchangeRepair exchangeRepairs;
    private final SourceProviderNamespaces sourceNamespaces;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceRoots workspaceRoots;
    private final CredentialBundleConverter credentialBundleConverter;
    private final AccountMembershipQuery membershipQuery;
    private final TransactionTemplate transactionTemplate;
    private final List<ConnectionStrategy> strategies;

    public String workspaceSlug(long workspaceId) {
        return workspaces
                .findState(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace does not exist"))
                .slug();
    }

    public OAuthCallbackService(
            ConnectionRepository connectionRepository,
            ConnectionService connectionService,
            WorkspaceSummaryQuery workspaces,
            WorkspaceRoots workspaceRoots,
            CredentialBundleConverter credentialBundleConverter,
            AccountMembershipQuery membershipQuery,
            PlatformTransactionManager transactionManager,
            ProviderResourceRegistrations registrations,
            OAuthExchangeRepair exchangeRepairs,
            SourceProviderNamespaces sourceNamespaces,
            List<ConnectionStrategy> strategies) {
        this.strategies = strategies;
        this.registrations = registrations;
        this.sourceNamespaces = sourceNamespaces;
        this.exchangeRepairs = exchangeRepairs;
        this.connectionRepository = connectionRepository;
        this.connectionService = connectionService;
        this.workspaces = workspaces;
        this.workspaceRoots = workspaceRoots;
        this.credentialBundleConverter = credentialBundleConverter;
        this.membershipQuery = membershipQuery;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** The connection that the person reconnects, or null for a first connection. Both only while the attempt counts. */
    @Transactional(readOnly = true)
    public @Nullable Connection findAttemptConnection(StateBinding binding) {
        if (binding.connectionId() == null) {
            var sameKind = connectionsOfKind(binding);
            // Which instance the person chose is not known yet. An active one can be the same.
            if (sameKind.stream().noneMatch(connection -> connection.getState() == IntegrationState.ACTIVE))
                requireUnchanged(binding, sameKind);
            return null;
        }
        Connection owner = connectionRepository
                .findByIdAndWorkspaceId(binding.connectionId(), binding.workspaceId())
                .orElseThrow(OAuthCallbackService::superseded);
        if (owner.getKind() != binding.kind() || owner.getLifecycleGeneration() != binding.lifecycleGeneration()) {
            throw superseded();
        }
        return owner;
    }

    private List<Connection> connectionsOfKind(StateBinding attempt) {
        return connectionRepository.findByWorkspaceId(attempt.workspaceId()).stream()
                .filter(connection -> connection.getKind() == attempt.kind())
                .toList();
    }

    private static void requireUnchanged(StateBinding attempt, List<Connection> sameKind) {
        if (sameKind.stream().mapToLong(Connection::getLifecycleGeneration).sum() != attempt.lifecycleGeneration())
            throw superseded();
    }

    /** Not a {@link TargetRefusedException}: after an exchange, the evidence of the issued token must stay. */
    private static IllegalStateException superseded() {
        return new IllegalStateException("This connection request was superseded. Start a new connection.");
    }

    /**
     * Completes a first connection. The row that holds the verified instance is connected again, or else the workspace
     * gets a new one.
     */
    public Connection completeFirstConnection(StateBinding attempt, ConnectFinalization.Completed completed) {
        return complete(
                attempt.kind(),
                attempt.workspaceId(),
                completed,
                attempt.actorAccountId(),
                () -> firstConnection(attempt, completed));
    }

    /**
     * An attempt can refresh the instance that is active now. It cannot connect one that ended after the person started,
     * and no other instance either.
     */
    private Connection firstConnection(StateBinding attempt, ConnectFinalization.Completed completed) {
        // Held first, as an automatic bind does. It refuses a removed workspace, which may have no connection to show
        // it.
        Workspace workspace = workspaceRoots.beginConnection(attempt.workspaceId());
        var sameKind = connectionsOfKind(attempt);
        String instanceKey = completed.instanceKey();
        Optional<Connection> known = sameKind.stream()
                .filter(connection -> instanceKey.equals(connection.getInstanceKey()))
                .findFirst();
        if (known.isEmpty() || known.get().getState() != IntegrationState.ACTIVE) requireUnchanged(attempt, sameKind);
        // A request that an earlier version started and nobody finished left a row without an instance.
        return known.or(() -> sameKind.stream()
                        .filter(connection -> connection.getInstanceKey() == null)
                        .findFirst())
                .orElseGet(() -> {
                    connectedElsewhere(attempt.kind(), attempt.workspaceId(), instanceKey, attempt.actorAccountId())
                            .ifPresent(conflict -> {
                                throw new InstanceConnectedElsewhereException(conflict, null);
                            });
                    return connectionRepository.save(new Connection(
                            workspace, attempt.kind(), instanceKey, Objects.requireNonNull(completed.config())));
                });
    }

    /**
     * Finalize the successful OAuth flow of a connection that the attempt named: stamp instance_key + display_name,
     * persist the credential placeholder, and activate it with an audit row attributed to {@code actorAccountId}.
     *
     * <p>Throws {@link InstanceConnectedElsewhereException} if another workspace holds the Slack
     * team or GitHub App installation, and {@link IllegalStateException} if the transition guard
     * rejects the move (e.g. the Connection was UNINSTALLED between create and finalize). The
     * controller translates both into HTTP 409.
     */
    public Connection completeConnection(
            Connection pending, ConnectFinalization.Completed completed, @Nullable Long actorAccountId) {
        return complete(pending.getKind(), pending.getWorkspace().getId(), completed, actorAccountId, () -> pending);
    }

    private Connection complete(
            IntegrationKind kind,
            long workspaceId,
            ConnectFinalization.Completed completed,
            @Nullable Long actorAccountId,
            Supplier<Connection> chosen) {
        try {
            return Objects.requireNonNull(transactionTemplate.execute(
                    status -> completeLocked(kind, workspaceId, completed, actorAccountId, chosen)));
        } catch (RuntimeException rejected) {
            RuntimeException failure = completionFailure(kind, workspaceId, completed, actorAccountId, rejected);
            boolean deterministic = failure instanceof TargetRefusedException
                    || failure instanceof InstanceConnectedElsewhereException
                    || failure instanceof ResponseStatusException;
            if (completed.exchangeAttemptId() != null) {
                if (deterministic) exchangeRepairs.discard(completed.exchangeAttemptId());
                else exchangeRepairs.uncertain(completed.exchangeAttemptId());
            }
            // GitHub's installation predates this callback. A local adoption failure needs no upstream removal.
            throw failure;
        }
    }

    private RuntimeException completionFailure(
            IntegrationKind kind,
            long workspaceId,
            ConnectFinalization.Completed completed,
            @Nullable Long actorAccountId,
            RuntimeException rejected) {
        ExclusiveInstance exclusive = EXCLUSIVE_INSTANCES.get(kind);
        if (rejected instanceof DataIntegrityViolationException taken
                && ONE_FOR_EACH_WORKSPACE.stream()
                        .anyMatch(index -> DataIntegrityViolationConstraints.hasName(taken, index))) {
            // Two connections at once: the one that commits first decides, and the evidence of the other's token stays.
            return new IllegalStateException("The workspace was connected in the meantime.", taken);
        }
        if (!(rejected instanceof DataIntegrityViolationException violation)
                || exclusive == null
                || !DataIntegrityViolationConstraints.hasName(violation, exclusive.index())) return rejected;
        try {
            // A concurrent connect can commit after the ownership check.
            return connectedElsewhere(kind, workspaceId, completed.instanceKey(), actorAccountId)
                    .<RuntimeException>map(conflict -> new InstanceConnectedElsewhereException(conflict, violation))
                    .orElse(violation);
        } catch (RuntimeException unavailable) {
            violation.addSuppressed(unavailable);
            return violation;
        }
    }

    private Connection completeLocked(
            IntegrationKind kind,
            long workspaceId,
            ConnectFinalization.Completed completed,
            @Nullable Long actorAccountId,
            Supplier<Connection> chosen) {
        // The activation below waits for the copy fence, which comes before the connection row.
        sourceNamespaces.holdBeforeConnection();
        var target = new IntegrationRef(kind, workspaceId, completed.instanceKey());
        var adapters =
                strategies.stream().filter(s -> s.kind() == target.kind()).toList();
        adapters.forEach(adapter -> adapter.holdForCompletion(target));
        Connection pending = chosen.get();
        Connection current = registrations.prepareCredentialCompletion(
                pending,
                completed.config() == null ? pending.getConfig() : completed.config(),
                completed.credentials(),
                completed.exchangeAttemptId());
        Connection connection = resolveCompletionTarget(current, completed, actorAccountId);
        if (completed.exchangeAttemptId() != null) exchangeRepairs.discard(completed.exchangeAttemptId());
        applyVendorMetadata(connection, completed);
        connection.setCredentials(completed.credentials(), credentialBundleConverter);
        connection = connectionRepository.save(connection);

        String correlationId = "oauth-" + completed.instanceKey() + "-" + UUID.randomUUID();
        connection = connectionService.transition(
                connection,
                TransitionRequest.byAccount(
                        IntegrationState.ACTIVE,
                        "OAUTH_COMPLETE",
                        "USER",
                        actorAccountId,
                        correlationId,
                        completed.displayName()));
        adapters.forEach(adapter -> adapter.afterCompletion(target));
        log.info(
                "OAuth complete: kind={} workspace={} connection={} instanceKey={} actor={}",
                connection.getKind(),
                workspaceId,
                connection.getId(),
                sanitizeForLog(completed.instanceKey()),
                actorAccountId);
        return connection;
    }

    /** Callback hints are unverified: preflight checks only this workspace's target before exchange. */
    @Transactional(readOnly = true)
    public void validateKnownCallbackTarget(Connection connection, Map<String, String> params) {
        String claimed = connection.getKind() == IntegrationKind.GITHUB
                ? params.get("installation_id")
                : params.getOrDefault("team_id", params.get("team"));
        if (claimed != null && !claimed.isBlank()) validateLocalTarget(connection, claimed);
    }

    private void validateTarget(Connection connection, String instanceKey, @Nullable Long actorAccountId) {
        validateLocalTarget(connection, instanceKey);
        if (!EXCLUSIVE_INSTANCES.containsKey(connection.getKind()) || instanceKey.isBlank()) return;
        Optional<String> conflict = connectedElsewhere(
                connection.getKind(), connection.getWorkspace().getId(), instanceKey, actorAccountId);
        if (conflict.isPresent()) throw new InstanceConnectedElsewhereException(conflict.get(), null);
    }

    private void validateLocalTarget(Connection connection, String instanceKey) {
        if (!EXCLUSIVE_INSTANCES.containsKey(connection.getKind()) || instanceKey.isBlank()) return;
        long workspaceId = connection.getWorkspace().getId();
        var existing = connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(
                workspaceId, connection.getKind(), instanceKey);
        if (existing.isPresent() && !Objects.equals(existing.get().getId(), connection.getId())) {
            throw new TargetRefusedException(
                    "This authorization does not belong to that connection. Start the connection again.");
        }
        if (connection.getInstanceKey() != null
                && !instanceKey.equals(connection.getInstanceKey())
                && connection.getState() != IntegrationState.UNINSTALLED) {
            throw new TargetRefusedException(
                    "Disconnect the current connection before connecting a different provider instance.");
        }
    }

    private Connection resolveCompletionTarget(
            Connection connection, ConnectFinalization.Completed completed, @Nullable Long actorAccountId) {
        String instanceKey = completed.instanceKey();
        validateTarget(connection, instanceKey, actorAccountId);
        if (!EXCLUSIVE_INSTANCES.containsKey(connection.getKind())
                || instanceKey.isBlank()
                || connection.getInstanceKey() == null
                || instanceKey.equals(connection.getInstanceKey())) return connection;
        return connectionRepository.save(new Connection(
                connection.getWorkspace(),
                connection.getKind(),
                instanceKey,
                completed.config() == null ? connection.getConfig() : completed.config()));
    }

    /**
     * Why {@code instanceKey} cannot be connected to {@code workspaceId}, if another workspace holds it. The holder is
     * named only to an administrator of it; the log names it for the operator.
     */
    private Optional<String> connectedElsewhere(
            IntegrationKind kind, long workspaceId, String instanceKey, @Nullable Long actorAccountId) {
        ExclusiveInstance exclusive = EXCLUSIVE_INSTANCES.get(kind);
        if (exclusive == null) {
            return Optional.empty();
        }
        return connectionRepository
                .findAllByKindAndInstanceKeyAndStateIn(kind, instanceKey, exclusive.holdingStates())
                .stream()
                .map(Connection::getWorkspace)
                .filter(owner -> owner.getId() != workspaceId)
                .findFirst()
                .map(owner -> {
                    log.warn(
                            "Rejected {} connect: instanceKey={} is held by workspace={}, target workspace={}",
                            kind,
                            sanitizeForLog(instanceKey),
                            owner.getId(),
                            workspaceId);
                    return administers(owner.getId(), actorAccountId)
                            ? "This "
                                    + exclusive.noun()
                                    + " is already connected to the Hephaestus workspace \""
                                    + owner.getDisplayName()
                                    + "\" ("
                                    + owner.getWorkspaceSlug()
                                    + "). Disconnect "
                                    + exclusive.provider()
                                    + " there before you connect it here."
                            : "This "
                                    + exclusive.noun()
                                    + " is already connected to another Hephaestus workspace. A workspace admin there must disconnect "
                                    + exclusive.provider()
                                    + " first.";
                });
    }

    /** The OAuth state's {@code actorAccountId} is the initiating account id; anything else is not an administrator. */
    private boolean administers(long workspaceId, @Nullable Long actorAccountId) {
        if (actorAccountId == null) {
            return false;
        }
        return membershipQuery.isAdministrator(workspaceId, actorAccountId);
    }

    private static void applyVendorMetadata(Connection connection, ConnectFinalization.Completed completed) {
        if (completed.instanceKey() != null) {
            connection.bindInstanceKey(completed.instanceKey());
        }
        if (completed.displayName() != null) {
            connection.setDisplayName(completed.displayName());
        }
        // Slack finalization can return resolved team metadata.
        // A null config retains the pending connection metadata.
        if (completed.config() != null) {
            connection.setConfig(refreshedConfig(connection, completed.config()));
        }
    }

    /**
     * Reauthorizing the Slack team an active connection already holds refreshes its credential and team
     * name only: the provider knows nothing of the workspace's retention or streams, so its defaults must not replace
     * them. An uninstalled row starts over, because disconnecting erased what those settings governed.
     */
    private static ConnectionConfig refreshedConfig(Connection connection, ConnectionConfig vendor) {
        if (connection.getState() == IntegrationState.ACTIVE
                && vendor instanceof ConnectionConfig.SlackConfig refreshed
                && connection.getConfig() instanceof ConnectionConfig.SlackConfig current
                && refreshed.teamId() != null
                && refreshed.teamId().equals(current.teamId())) {
            return new ConnectionConfig.SlackConfig(
                    refreshed.teamId(),
                    refreshed.botUserId(),
                    refreshed.botTokenFingerprint(),
                    refreshed.teamName(),
                    current.retentionDays(),
                    current.enabledStreams());
        }
        return vendor;
    }

    /** A Slack team or GitHub App installation that another workspace holds; the message is safe to show the caller. */
    private static final class TargetRefusedException extends IllegalStateException {
        @Serial
        private static final long serialVersionUID = 1L;

        private TargetRefusedException(String message) {
            super(message);
        }
    }

    static final class InstanceConnectedElsewhereException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        InstanceConnectedElsewhereException(String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }
}
