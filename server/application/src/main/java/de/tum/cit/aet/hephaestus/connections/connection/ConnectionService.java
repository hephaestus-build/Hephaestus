package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.connection.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionResourcesChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.spi.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Connection lookups and state transitions. {@link Connection#transitionTo} owns the state guard.
 * The application service holds the scoped lifecycle lock and checks the audit identity before local erasure;
 * same-state calls and recorded deliveries are no-ops.
 */
@Service
public class ConnectionService {

    private static final Logger log = LoggerFactory.getLogger(ConnectionService.class);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConnectionRepository connectionRepository;
    private final ConnectionAuditRepository auditRepository;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher eventPublisher;
    private final ActiveSyncJobFence activeSyncJobs;

    private final ConnectionLifecycleEffects lifecycleEffects;
    private final CredentialReader credentialReader;
    private final ActiveScmConnections activeScm;
    private final SourceProviderNamespaces sourceNamespaces;
    private final Clock clock;
    private final ProviderResourceRepairs resourceRepairs;
    private final ProviderResourceRegistrations resourceRegistrations;

    private final PrivacyJournal journal;

    public ConnectionService(
            ConnectionRepository connectionRepository,
            ConnectionAuditRepository auditRepository,
            CredentialBundleConverter credentialConverter,
            ApplicationEventPublisher eventPublisher,
            ActiveSyncJobFence activeSyncJobs,
            CredentialReader credentialReader,
            SourceProviderNamespaces sourceNamespaces,
            Clock clock,
            ProviderResourceRepairs resourceRepairs,
            ProviderResourceRegistrations resourceRegistrations,
            ActiveScmConnections activeScm,
            PrivacyJournal journal) {
        this.journal = journal;
        this.connectionRepository = connectionRepository;
        this.activeScm = activeScm;
        this.clock = clock;
        this.resourceRepairs = resourceRepairs;
        this.resourceRegistrations = resourceRegistrations;
        this.sourceNamespaces = sourceNamespaces;
        this.credentialReader = credentialReader;
        this.auditRepository = auditRepository;
        this.credentialConverter = credentialConverter;
        this.eventPublisher = eventPublisher;
        this.activeSyncJobs = activeSyncJobs;
        this.lifecycleEffects = new ConnectionLifecycleEffects(eventPublisher);
    }

    /**
     * Checks the destination before reading credentials, from the same connection snapshot. A failed
     * credential read propagates without marking a caller's transaction rollback-only.
     */
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public Optional<BearerConnection> findActiveBearerConnection(
            long workspaceId, IntegrationKind kind, Function<ConnectionConfig, @Nullable String> serverForConfig) {
        return connectionRepository.findActive(workspaceId, kind).flatMap(connection -> {
            String serverUrl = serverForConfig.apply(connection.getConfig());
            if (serverUrl == null) return Optional.empty();
            return credentialReader
                    .credentialsOf(connection)
                    .filter(BearerToken.class::isInstance)
                    .map(BearerToken.class::cast)
                    .map(bearer -> new BearerConnection(serverUrl, bearer));
        });
    }

    public record BearerConnection(String serverUrl, BearerToken bearer) {}

    @Transactional(readOnly = true)
    public Optional<Connection> findActive(long workspaceId, IntegrationKind kind) {
        return connectionRepository.findActive(workspaceId, kind);
    }

    @Transactional(readOnly = true)
    public List<Connection> findActiveConnections(long workspaceId, IntegrationKind kind) {
        return connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspaceId, IntegrationState.ACTIVE, List.of(kind));
    }

    /**
     * Ids of every workspace with a Connection of the given kind in one of the states — the fan-out a periodic sync
     * scheduler iterates so a freshly connected workspace is picked up even before it has mirrored any data.
     */
    @Transactional(readOnly = true)
    public List<Long> findWorkspaceIdsWithConnection(IntegrationKind kind, IntegrationState... states) {
        List<Long> ids = new ArrayList<>();
        for (IntegrationState state : states) {
            ids.addAll(connectionRepository.findWorkspaceIdsByKindAndState(kind, state));
        }
        return ids;
    }

    /**
     * Kind of the workspace's SCM Connection. The invariant is "one workspace, one
     * SCM provider" — if both ACTIVE rows exist that's corrupt data and we fail loud.
     */
    @Transactional(readOnly = true)
    public Optional<IntegrationKind> findActiveProviderKind(long workspaceId) {
        return activeScm.kind(workspaceId);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitHubAppConfig> findActiveGitHubAppConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitHubAppConfig)
                .map(c -> (ConnectionConfig.GitHubAppConfig) c);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitHubPatConfig> findActiveGitHubPatConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitHubPatConfig)
                .map(c -> (ConnectionConfig.GitHubPatConfig) c);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitLabConfig> findActiveGitLabConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitLabConfig)
                .map(c -> (ConnectionConfig.GitLabConfig) c);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.SlackConfig> findSlackConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.SLACK)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.SlackConfig)
                .map(c -> (ConnectionConfig.SlackConfig) c);
    }

    /**
     * Resolves the ACTIVE Outline Connection that registered the given change-notification
     * subscription id, returning its workspace and the route the subscription posts to. The
     * subscription id comes from a delivery body; the consumer accepts the delivery only when the
     * route it was received on is the one returned here. Empty when no ACTIVE Outline connection
     * carries that subscription (or it has no stored route).
     *
     * <p>Reached once per consumed delivery, so it is a single indexed probe, never a scan over the
     * connected fleet. {@link ConnectionRepository#findOutlineSubscriptionsBySubscriptionId}
     * supplies exactly that.
     *
     * <p>Fail-closed on ambiguity: a subscription id is globally unique at Outline, so more than one
     * ACTIVE match means corrupt data. We reject the delivery rather than pick a row — guessing would
     * let a hostile/duplicated row decide which workspace a delivery refreshes.
     */
    @Transactional(readOnly = true)
    public Optional<OutlineSubscription> findOutlineSubscription(@Nullable String subscriptionId) {
        if (subscriptionId == null || subscriptionId.isBlank()) {
            return Optional.empty();
        }
        List<ConnectionRepository.OutlineSubscriptionProjection> matches =
                connectionRepository.findOutlineSubscriptionsBySubscriptionId(subscriptionId);
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        if (matches.size() > 1) {
            // Never log the (attacker-supplied) subscription id itself.
            log.error(
                    "Outline webhook subscription id matches {} ACTIVE connections — rejecting delivery; out-of-band fix required",
                    matches.size());
            return Optional.empty();
        }
        ConnectionRepository.OutlineSubscriptionProjection match = matches.getFirst();
        String route = match.getRoute();
        String serverUrl = match.getServerUrl();
        if (route == null
                || route.isBlank()
                || serverUrl == null
                || serverUrl.isBlank()
                || match.getWorkspaceId() == null) {
            return Optional.empty();
        }
        return Optional.of(new OutlineSubscription(match.getWorkspaceId(), serverUrl, route));
    }

    public record OutlineSubscription(long workspaceId, String serverUrl, String route) {}

    /**
     * Decrypts the stored {@link BearerToken} for the workspace's ACTIVE Connection,
     * if any. A credential the configured keys cannot read surfaces as {@link CredentialUnreadableException}.
     * That exception leaves a joined transaction committable, so a batch over every workspace can skip
     * the unreadable one and still return the others.
     */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind) {
        return connectionRepository
                .findActive(workspaceId, kind)
                .flatMap(credentialReader::credentialsOf)
                .flatMap(b -> b instanceof BearerToken bt ? Optional.of(bt) : Optional.empty());
    }

    /**
     * The Connection by id within its workspace, regardless of state. Deactivation-time cleanup
     * (e.g. tearing down a vendor webhook) runs after the row left ACTIVE, so {@link #findActive}
     * can no longer resolve it.
     */
    @Transactional(readOnly = true)
    public Optional<Connection> findInWorkspace(long workspaceId, long connectionId) {
        return connectionRepository.findByIdAndWorkspaceId(connectionId, workspaceId);
    }

    /** Resolves by connection id, then instance key, then active connection. */
    @Transactional(readOnly = true)
    public Optional<Connection> findReferenced(IntegrationRef ref) {
        if (ref.connectionId() != null) {
            return connectionRepository
                    .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                    .filter(c -> c.getKind() == ref.kind());
        }
        if (ref.instanceKey() != null) {
            return connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(
                    ref.workspaceId(), ref.kind(), ref.instanceKey());
        }
        return connectionRepository.findActive(ref.workspaceId(), ref.kind());
    }

    /**
     * Decrypts the stored {@link BearerToken} of one Connection regardless of state. Empty once
     * credentials were purged (the UNINSTALLED transition) — SUSPENDED rows still resolve.
     */
    @Transactional(readOnly = true)
    public Optional<BearerToken> findBearerToken(long workspaceId, long connectionId) {
        return connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .flatMap(credentialReader::credentialsOf)
                .flatMap(b -> b instanceof BearerToken bt ? Optional.of(bt) : Optional.empty());
    }

    /**
     * Mutates the active connection's config. The mutator must be pure: it runs again after the lifecycle lock
     * refreshes the current config, so a concurrent project stop or other setting is retained.
     */
    @Transactional
    public Optional<Connection> updateConfig(
            long workspaceId, IntegrationKind kind, UnaryOperator<ConnectionConfig> mutator) {
        return connectionRepository.findActive(workspaceId, kind).flatMap(connection -> {
            ConnectionConfig planned = connection.getConfig().updatedBy(mutator);
            // The copy fence comes before the identity coordination and the connection row (ProviderSyncLocks).
            boolean plannedMove = movesNamespace(connection.getConfig(), planned);
            if (plannedMove) sourceNamespaces.holdBeforeConnection();
            Class<?> mode = connection.getConfig().getClass();
            var credential = resourceRepairs.retainedCredential(connection);
            var identities = new ArrayList<>(resourceRepairs.resources(
                    ProviderResourceRepairs.ref(connection), connection.getConfig(), credential));
            identities.addAll(resourceRepairs.resources(ProviderResourceRepairs.ref(connection), planned, credential));
            resourceRepairs.requireAdoptableChange(connection, planned, credential);
            connectionRepository.acquireLifecycleLock(connection.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(connection);
            if (connection.getState() != IntegrationState.ACTIVE) return Optional.empty();
            if (!mode.equals(connection.getConfig().getClass()))
                throw new TransientDataAccessResourceException("The connection mode changed during its config update");
            ConnectionConfig next = connection.getConfig().updatedBy(mutator);
            var currentCredential = resourceRepairs.retainedCredential(connection);
            var current = new ArrayList<>(resourceRepairs.resources(
                    ProviderResourceRepairs.ref(connection), connection.getConfig(), currentCredential));
            current.addAll(resourceRepairs.resources(ProviderResourceRepairs.ref(connection), next, currentCredential));
            resourceRepairs.requireCoordinated(identities, current);
            resourceRepairs.requireAdoptable(ProviderResourceRepairs.ref(connection), next, currentCredential);
            boolean namespaceChanged = movesNamespace(connection.getConfig(), next);
            // The copy fence was not taken before the lock, and it cannot be taken after it.
            if (namespaceChanged && !plannedMove)
                throw new TransientDataAccessResourceException(
                        "The connection server changed during its config update");
            connection.setConfig(next);
            if (namespaceChanged) sourceNamespaces.ensure(kind, next);
            return Optional.of(connectionRepository.save(connection));
        });
    }

    private static boolean movesNamespace(ConnectionConfig current, ConnectionConfig next) {
        return !Objects.equals(current.configuredUrl(), next.configuredUrl());
    }

    /** Explicit project stops also survive a paused connection and its later resumption. */
    @Transactional
    public Optional<Connection> updateGitLabProjectExclusions(
            long workspaceId, UnaryOperator<ConnectionConfig.GitLabProjectExclusions> mutator) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .or(() -> connectionRepository.findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        workspaceId, IntegrationKind.GITLAB, IntegrationState.SUSPENDED))
                .filter(connection -> {
                    connectionRepository.acquireLifecycleLock(connection.getId(), workspaceId);
                    Objects.requireNonNull(entityManager).refresh(connection);
                    return connection.getState() == IntegrationState.ACTIVE
                            || connection.getState() == IntegrationState.SUSPENDED;
                })
                .filter(connection -> connection.getConfig() instanceof ConnectionConfig.GitLabConfig)
                .map(connection -> {
                    var config = (ConnectionConfig.GitLabConfig) connection.getConfig();
                    connection.setConfig(config.withProjectExclusions(mutator.apply(config.projectExclusions())));
                    Connection saved = connectionRepository.save(connection);
                    eventPublisher.publishEvent(
                            new ConnectionResourcesChangedEvent(workspaceId, saved.getId(), IntegrationKind.GITLAB));
                    return saved;
                });
    }

    /**
     * Replace the credential blob on the workspace's ACTIVE Connection. Empty when no ACTIVE row
     * exists. A GitHub App connection runs on its installation, not on a stored token, so it refuses
     * one here, inside the write, rather than in a caller's earlier look at a row that may since have
     * changed mode. A non-null {@code expected} admits a provider answer only for the credential and
     * lifecycle that authorized its request.
     */
    @Transactional
    public Optional<BearerTokenReplacement> rotateBearerToken(
            long workspaceId, IntegrationKind kind, BearerToken bundle, @Nullable CredentialFence expected) {
        return connectionRepository.findActive(workspaceId, kind).flatMap(c -> {
            if (c.getConfig() instanceof ConnectionConfig.GitHubAppConfig) {
                throw new ConnectionModeConflictException("The GitHub connection of workspace "
                        + workspaceId
                        + " is an App installation. It uses no stored token, so there is nothing to replace.");
            }
            resourceRepairs.requireAdoptableChange(c, c.getConfig(), bundle);
            connectionRepository.acquireLifecycleLock(c.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(c);
            if (c.getState() != IntegrationState.ACTIVE
                    || c.getConfig() instanceof ConnectionConfig.GitHubAppConfig
                    || (expected != null && !expected.matches(c))) {
                return Optional.empty();
            }
            boolean replacedExisting = c.hasCredentials();
            c.setCredentials(bundle, credentialConverter);
            if (c.getConfig() instanceof ConnectionConfig.GitLabConfig cfg) {
                c.setConfig(cfg.withTokenMetadata(null));
            }
            // A manual save has no provider response. Retire the previous warning before the listener can
            // announce that the provider accepted the new token.
            if (expected == null) c.supersedeCredentialProblem();
            eventPublisher.publishEvent(new ConnectionCredentialsReplacedEvent(c.getId(), workspaceId, kind));
            return Optional.of(new BearerTokenReplacement(connectionRepository.save(c), replacedExisting));
        });
    }

    /** The credential and lifecycle that authorized an irreversible provider call. */
    public record CredentialFence(long connectionId, long credentialsGeneration, long lifecycleGeneration) {
        public boolean matches(Connection connection) {
            return connection.getId() == connectionId
                    && connection.getCredentialsGeneration() == credentialsGeneration
                    && connection.getLifecycleGeneration() == lifecycleGeneration;
        }
    }

    /**
     * Upsert the workspace's GitHub App binding to {@code installationId}. Retires
     * any non-matching SCM-side row first (clearing its credentials via the
     * {@link IntegrationState#UNINSTALLED} transition), then activates the
     * {@code (workspace, GITHUB, installationId)} row. An active binding keeps its state and
     * generation. A row that an admin suspended follows the account's name, but it stays suspended and retires nothing.
     *
     * @return whether the row is active
     * @throws IllegalStateException if an admin disconnected the row, or ended it after it was read
     * @throws org.springframework.web.server.ResponseStatusException if the removal of the installation at GitHub is
     *     still unresolved
     */
    @Transactional
    public boolean upsertGitHubAppConnection(
            Workspace workspace, long appId, long installationId, @Nullable String accountLogin, String correlationId) {
        String instanceKey = Long.toString(installationId);
        // It may retire one connection and then activate this one, which registers its namespace.
        sourceNamespaces.holdBeforeConnection();
        var ref = new IntegrationRef(IntegrationKind.GITHUB, workspace.getId(), instanceKey);
        resourceRepairs.requireAdoptable(
                ref,
                new ConnectionConfig.GitHubAppConfig(installationId, appId, accountLogin, null, Set.of()),
                null);

        var suspended = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(ref.workspaceId(), ref.kind(), instanceKey)
                .filter(row -> row.getState() == IntegrationState.SUSPENDED);
        if (suspended.isPresent()) {
            followAccountName(suspended.get(), appId, installationId, accountLogin);
            return false;
        }

        // Invariant: one ACTIVE GitHub Connection per workspace.
        for (Connection existing : connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspace.getId(), IntegrationState.ACTIVE, List.of(IntegrationKind.GITHUB))) {
            if (instanceKey.equals(existing.getInstanceKey())) {
                continue;
            }
            applyTransition(
                    existing,
                    new TransitionRequest(
                            IntegrationState.UNINSTALLED,
                            "REPLACED_BY_INSTALL",
                            "SYSTEM",
                            "github-install-" + installationId,
                            correlationId + "-retire-" + existing.getId(),
                            "Replaced by GitHub App installation " + installationId),
                    null,
                    /* fenceOnActiveSyncJob */ false, /* retainForTeardown */
                    false);
        }

        Connection connection = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspace.getId(), IntegrationKind.GITHUB, instanceKey)
                .orElseGet(() -> {
                    ConnectionConfig.GitHubAppConfig config =
                            new ConnectionConfig.GitHubAppConfig(installationId, appId, accountLogin, null, Set.of());
                    Connection fresh = new Connection(workspace, IntegrationKind.GITHUB, instanceKey, config);
                    fresh.setDisplayName(accountLogin);
                    return connectionRepository.save(fresh);
                });

        connection = followAccountName(connection, appId, installationId, accountLogin);

        if (connection.getState() != IntegrationState.ACTIVE) {
            connection = applyTransition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE,
                            Connection.AUTOMATIC_BIND,
                            "GITHUB_WEBHOOK",
                            "github-install-" + installationId,
                            correlationId,
                            "Linked workspace to GitHub App installation " + installationId),
                    null,
                    /* fenceOnActiveSyncJob */ false, /* retainForTeardown */
                    false);
            // An admin can end the connection after the caller looked. A bind that the history already holds then
            // changes nothing, so roll back what the caller wrote for it.
            if (connection.getState() != IntegrationState.ACTIVE)
                throw new IllegalStateException("Only a person can connect installation " + installationId + " again");
        }

        return true;
    }

    /** Refreshes the account's name in the row if GitHub renamed the account since the first bind. */
    private Connection followAccountName(
            Connection connection, long appId, long installationId, @Nullable String accountLogin) {
        if (accountLogin == null
                || accountLogin.isBlank()
                || !(connection.getConfig() instanceof ConnectionConfig.GitHubAppConfig current)
                || accountLogin.equals(current.orgLogin())) {
            return connection;
        }
        connection.setConfig(new ConnectionConfig.GitHubAppConfig(
                installationId, appId, accountLogin, current.serverUrl(), current.enabledStreams()));
        connection.setDisplayName(accountLogin);
        return connectionRepository.save(connection);
    }

    /**
     * Upsert + activate the workspace's PAT Connection row. Idempotent on
     * {@code (workspace, kind, instanceKey)}.
     */
    @Transactional
    public void provisionPatConnection(
            Workspace workspace,
            IntegrationKind kind,
            @Nullable String instanceKey,
            ConnectionConfig config,
            String token,
            String correlationId) {
        Connection connection = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspace.getId(), kind, instanceKey)
                .orElseGet(() -> {
                    Connection fresh = new Connection(workspace, kind, instanceKey, config);
                    fresh.setDisplayName(workspace.getAccountLogin());
                    return connectionRepository.save(fresh);
                });

        if (connection.getState() != IntegrationState.ACTIVE) {
            connection = applyTransition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE,
                            "PAT_PROVISIONED",
                            "SYSTEM",
                            "scm-connection-provisioner",
                            correlationId,
                            "Provisioned PAT connection on workspace creation"),
                    null,
                    /* fenceOnActiveSyncJob */ false, /* retainForTeardown */
                    false);
        }

        if (token != null && !token.isBlank()) {
            connection.setCredentials(new BearerToken(token, null), credentialConverter);
            connectionRepository.save(connection);
        }
    }

    /**
     * Transition the Connection to {@code req.next()}. Idempotent on same-state and on
     * duplicate {@code correlationId}; invalid transitions throw. Transitioning to
     * {@link IntegrationState#UNINSTALLED} clears credentials atomically.
     *
     * <p>Authoritative: a sync job in flight does NOT block this. Every caller here is the system or
     * the vendor stating a fact — workspace PURGE erasing credentials, a GitHub install replacing its
     * predecessor. None of them can be retried by a human
     * and none may be preempted by a background reconcile, so they win over the job and let it fail on
     * its own. Only the interactive admin door ({@link #disconnect}) fences, because only it has
     * someone to hand a 409 to.
     */
    @Transactional
    public Connection transition(Connection connection, TransitionRequest req) {
        return applyTransition(connection, req, null, /* fenceOnActiveSyncJob */ false, /* retainForTeardown */ false);
    }

    /**
     * The provider already removed the installation. Only a new transition authorizes local cleanup, and only then is
     * the result present. {@code refused} names the credential that the provider no longer accepts. A reconnect after
     * that answer changes the credential, so this compares it under the row lock and asks the caller to check again.
     */
    @Transactional
    public Optional<Connection> uninstallFromProvider(
            Connection connection, TransitionRequest req, CredentialFence refused) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Provider removal must transition to UNINSTALLED");
        }
        var ending = new AtomicBoolean();
        Connection ended = applyTransition(
                connection,
                req,
                locked -> {
                    if (!refused.matches(locked)) {
                        throw new OptimisticLockingFailureException(
                                "Connection " + locked.getId() + " changed after the provider refused its credential");
                    }
                    ending.set(true);
                },
                /* fenceOnActiveSyncJob */ false,
                /* retainForTeardown */ false);
        return ending.get() ? Optional.of(ended) : Optional.empty();
    }

    /**
     * Admin-initiated disconnect: the one door that refuses to uninstall out from under a running sync.
     *
     * <p>The fence is here rather than in {@link #applyTransition} because it trades availability for
     * tidiness — acceptable when an admin clicked a button and can be told "retry", never acceptable
     * for erasure or a vendor-driven uninstall.
     *
     * <p>It cannot wedge. Under the connection's lifecycle lock we first reap leases the hourly sweep
     * hasn't reached (so a job stranded by a pod crash frees the connection in minutes, not an hour —
     * the same inline reap "Sync now" already does), then request the surviving job's cancellation and
     * report it as a 409 naming that job id. The cancel request is durable even though we throw
     * ({@code noRollbackFor}), so this is a "retry in a moment", not a dead end: the runner aborts and
     * the admin's next click succeeds.
     *
     * <p>Once the fence and the state-machine check have passed, and while the row lock is still held,
     * the strategy erases the integration's local data in this transaction. An erase failure propagates
     * and rolls everything back, leaving the connection ACTIVE with its credentials so the admin can
     * retry. Provider teardown is prepared from the stored credentials before they are cleared, but runs
     * only after the transition commits, so a rolled-back disconnect never touches the provider. It is
     * best effort: an unreachable provider must not keep an erased workspace connected.
     *
     * @throws ConnectionBusyException 409 — a sync job still holds the connection; its cancellation has
     *                                 been requested, so retrying shortly will succeed
     */
    @Transactional(noRollbackFor = ConnectionBusyException.class)
    public Connection disconnect(Connection connection, TransitionRequest req, @Nullable ConnectionStrategy strategy) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Disconnect must transition to UNINSTALLED");
        }
        if (strategy == null && !connection.getKind().readerOnly()) {
            throw new IllegalStateException(
                    "We could not disconnect this integration because it is turned off on this instance. "
                            + "Ask your instance operator to turn it on, then disconnect again.");
        }
        // One transition call: a reader-only kind without a strategy has no local data to erase or tear down.
        return applyTransition(
                connection,
                req,
                strategy == null
                        ? null
                        : locked -> {
                            var ref = new IntegrationRef(
                                    locked.getKind(),
                                    locked.getWorkspace().getId(),
                                    locked.getInstanceKey(),
                                    locked.getId());
                            Objects.requireNonNull(strategy).eraseLocalData(ref);
                            // The erasure's fact commits with the erasure, and only a transition that erased records
                            // it.
                            ConnectionErasures.record(
                                    journal, Objects.requireNonNull(locked.getId()), ref.workspaceId());
                        },
                /* fenceOnActiveSyncJob */ true,
                /* retainForTeardown */ strategy != null);
    }

    /**
     * Disconnects for mandatory erasure without allowing a sync job to delay credential removal. {@code
     * revoke} runs with this transaction suspended, so its provider calls hold no transaction open; its
     * failure still propagates and rolls the transition back. Local data is then erased under the
     * lifecycle lock before the connection loses its source authority or credentials. Without {@code erase} the
     * connection has no local data of its own to erase, so the disconnect records no connection erasure.
     */
    @Transactional
    public Connection disconnectForErasure(Connection connection, TransitionRequest req, @Nullable Runnable erase) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Disconnect must transition to UNINSTALLED");
        }
        return applyTransition(
                connection,
                req,
                locked -> {
                    resourceRegistrations.requestRemoval(locked, false);
                    if (erase == null) return;
                    erase.run();
                    ConnectionErasures.record(
                            journal,
                            Objects.requireNonNull(locked.getId()),
                            locked.getWorkspace().getId());
                },
                /* fenceOnActiveSyncJob */ false, /* retainForTeardown */
                false);
    }

    /**
     * {@code retainForTeardown} keeps an UNINSTALLED connection's credential and provider ids for
     * {@link ProviderTeardown}, which removes them at the provider and then here; otherwise they go now.
     */
    private Connection applyTransition(
            Connection requested,
            TransitionRequest req,
            @Nullable Consumer<Connection> beforeLocalTransition,
            boolean fenceOnActiveSyncJob,
            boolean retainForTeardown) {
        // An activation registers the connection's namespace, which waits for the copy fence. The fence comes before
        // the identity coordination and the connection row (ProviderSyncLocks).
        if (req.next() == IntegrationState.ACTIVE) sourceNamespaces.holdBeforeConnection();
        // For a persisted argument the row transitioned below is the one re-read under the
        // lifecycle
        // lock, never the caller's possibly-stale instance.
        var credential = resourceRepairs.retainedCredential(requested);
        var requestedRef = ProviderResourceRepairs.ref(requested);
        long workspaceId = requestedRef.workspaceId();
        var identities = new ArrayList<>(resourceRepairs.resources(requestedRef, requested.getConfig(), credential));
        if (req.next() == IntegrationState.ACTIVE) {
            ConnectionConfig next = requested.getConfig();
            if (requested.getState() != IntegrationState.ACTIVE) {
                if (next instanceof ConnectionConfig.GitLabConfig gitlab) next = gitlab.withGitlabWebhookId(null);
                else if (next instanceof ConnectionConfig.OutlineConfig outline)
                    next = outline.withWebhookSubscription(null, null);
            }
            identities.addAll(resourceRepairs.resources(requestedRef, next, credential));
            resourceRepairs.requireAdoptableChange(requested, next, credential);
        } else {
            resourceRepairs.coordinate(identities);
        }
        Connection connection = requested;
        if (requested.getId() != null) {
            long connectionId = requested.getId();
            connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
            connectionRepository.lockBindingGuard(connectionId, workspaceId);
            Long persistedVersion = connectionRepository
                    .findLifecycleVersion(connectionId, workspaceId)
                    .orElseThrow();
            connection = connectionRepository
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
            if (!Objects.equals(connection.getVersion(), persistedVersion)) {
                Objects.requireNonNull(entityManager).refresh(connection);
            }
            resourceRepairs.requireCoordinated(
                    identities,
                    resourceRepairs.resources(
                            ProviderResourceRepairs.ref(connection),
                            connection.getConfig(),
                            resourceRepairs.retainedCredential(connection)));
        }
        IntegrationState current = connection.getState();
        if (current == req.next()) {
            if (req.next() == IntegrationState.UNINSTALLED && connection.getId() != null) {
                journal.confirmPending(
                        PrivacyJournalKind.CONNECTION_ERASED,
                        Map.of("workspaceId", workspaceId, "connectionId", connection.getId()));
            }
            log.debug("Connection {} already in state {}, no-op", connection.getId(), req.next());
            return connection;
        }
        if (auditRepository.containsEvent(connection.getId(), workspaceId, req.eventType(), req.correlationId())) {
            if (req.next() == IntegrationState.UNINSTALLED && connection.getId() != null) {
                journal.confirmPending(
                        PrivacyJournalKind.CONNECTION_ERASED,
                        Map.of("workspaceId", workspaceId, "connectionId", connection.getId()));
            }
            log.info(
                    "Skipped recorded connection event: connectionId={}, current={}, requested={}, eventType={}, correlationId={}",
                    connection.getId(),
                    current,
                    req.next(),
                    req.eventType(),
                    req.correlationId());
            return connection;
        }
        connection.requireTransitionTo(req.next(), req.eventType());
        if (fenceOnActiveSyncJob) {
            // The state guard passes before cancellation or erasure can write anything.
            long connectionId = connection.getId();
            activeSyncJobs.requestCancelForTeardown(workspaceId, connectionId).ifPresent(activeJobId -> {
                throw new ConnectionBusyException(connectionId, activeJobId);
            });
        }
        if (req.next() == IntegrationState.ACTIVE) {
            if (current == IntegrationState.SUSPENDED
                    && (connection.getKind() == IntegrationKind.GITLAB
                            || connection.getKind() == IntegrationKind.OUTLINE)
                    && !connection.providerRepairWasCaptured()) {
                resourceRegistrations.requestRemoval(connection, current == IntegrationState.SUSPENDED);
            }
            connection.detachProviderWebhook();
            sourceNamespaces.ensure(connection.getKind(), connection.getConfig());
        }
        if (beforeLocalTransition != null) {
            beforeLocalTransition.accept(connection);
        }
        ConnectionAudit audit = new ConnectionAudit(
                connection,
                req.eventType(),
                current,
                req.next(),
                req.actorKind(),
                req.actorRef(),
                req.correlationId(),
                req.detail());
        audit.setActorAccountId(req.actorAccountId());
        auditRepository.save(audit);
        if ((req.next() == IntegrationState.UNINSTALLED && retainForTeardown)
                || req.next() == IntegrationState.SUSPENDED) {
            resourceRegistrations.requestRemoval(connection, req.next() == IntegrationState.SUSPENDED);
        }
        connection.transitionTo(req.next(), req.eventType(), req.detail());
        Instant now = clock.instant();
        if (req.next() == IntegrationState.UNINSTALLED) {
            if (retainForTeardown) {
                connection.requestProviderTeardown(now);
                connection.markProviderRepairCaptured();
            } else {
                connection.releaseProviderFootprint(credentialConverter);
            }
        }
        if (req.next() == IntegrationState.ACTIVE) connection.finishProviderCredentialRetention();
        Connection saved = connectionRepository.save(connection);
        if (req.next() == IntegrationState.UNINSTALLED && retainForTeardown) {
            eventPublisher.publishEvent(new ProviderTeardownRequested(
                    Objects.requireNonNull(saved.getId()),
                    saved.getWorkspace().getId(),
                    saved.getCredentialsGeneration()));
        }
        lifecycleEffects.publishLifecycleEvent(saved, current, req.next());
        return saved;
    }

    /**
     * Parameter object for {@link #transition}. A correlation identifies one event for the stored connection,
     * across reconnects. Null is one identity too, as the audit index requires. A new event must use a distinct
     * non-null delivery or request ID; reconnect never makes an old delivery new again.
     */
    public record TransitionRequest(
            IntegrationState next,
            String eventType,
            String actorKind,
            @Nullable String actorRef,
            @Nullable String correlationId,
            @Nullable String detail,
            @Nullable Long actorAccountId) {
        public TransitionRequest {
            if (("ADMIN".equals(actorKind) || "USER".equals(actorKind)) && actorRef != null)
                throw new IllegalArgumentException("Personal actors require a typed account reference");
        }

        /** Provider and system events have no account actor. */
        public TransitionRequest(
                IntegrationState next,
                String eventType,
                String actorKind,
                @Nullable String actorRef,
                @Nullable String correlationId,
                @Nullable String detail) {
            this(next, eventType, actorKind, actorRef, correlationId, detail, null);
        }

        public static TransitionRequest byAccount(
                IntegrationState next,
                String eventType,
                String actorKind,
                @Nullable Long accountId,
                @Nullable String correlationId,
                @Nullable String detail) {
            return new TransitionRequest(next, eventType, actorKind, null, correlationId, detail, accountId);
        }
    }
}
