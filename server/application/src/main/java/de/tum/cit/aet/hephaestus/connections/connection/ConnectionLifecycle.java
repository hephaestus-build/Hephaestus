package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Connects and ends a connection. {@link #activate} and {@link #end} own the order: the locks, the checks, the erasure,
 * the history entry and the state. A call for the state that the connection already has changes nothing. A call for a
 * connection that ended or came back after the caller read it fails.
 */
@Component
public class ConnectionLifecycle implements ProviderUninstalls {
    private static final Logger log = LoggerFactory.getLogger(ConnectionLifecycle.class);

    private final ConnectionRepository connectionRepository;
    private final ConnectionAuditRepository auditRepository;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher eventPublisher;
    private final ActiveSyncJobFence activeSyncJobs;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ProviderNames.Registered tools;
    private final Clock clock;
    private final ProviderResourceRepairs resourceRepairs;
    private final ProviderResourceRegistrations resourceRegistrations;
    private final PrivacyJournal journal;
    private final ConnectionLifecycleEffects lifecycleEffects;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ConnectionLifecycle(
            ConnectionRepository connectionRepository,
            ConnectionAuditRepository auditRepository,
            CredentialBundleConverter credentialConverter,
            ApplicationEventPublisher eventPublisher,
            ActiveSyncJobFence activeSyncJobs,
            SourceProviderNamespaces sourceNamespaces,
            Clock clock,
            ProviderResourceRepairs resourceRepairs,
            ProviderResourceRegistrations resourceRegistrations,
            PrivacyJournal journal,
            ProviderNames.Registered tools) {
        this.connectionRepository = connectionRepository;
        this.auditRepository = auditRepository;
        this.credentialConverter = credentialConverter;
        this.eventPublisher = eventPublisher;
        this.activeSyncJobs = activeSyncJobs;
        this.sourceNamespaces = sourceNamespaces;
        this.clock = clock;
        this.resourceRepairs = resourceRepairs;
        this.resourceRegistrations = resourceRegistrations;
        this.journal = journal;
        this.tools = tools;
        this.lifecycleEffects = new ConnectionLifecycleEffects(eventPublisher);
    }

    /**
     * Connects with a credential that the strategy checked. The result of that check is the authority to connect a
     * connection again that ended, so it must be about the instance of {@code connection}.
     */
    @Transactional
    public Connection connect(Connection connection, ConnectInitiation.Inline checked, @Nullable Long accountId) {
        requireSameInstance(connection, checked.instanceKey());
        return activate(
                connection,
                Cause.byAccount(
                        "INITIATE",
                        "ADMIN",
                        accountId,
                        "initiate-" + connection.getId() + "-" + UUID.randomUUID(),
                        "Inline credentials accepted"),
                ConnectAuthority.CHECKED_AT_PROVIDER);
    }

    /** As {@link #connect(Connection, ConnectInitiation.Inline, Long)}, after the person came back from the provider. */
    @Transactional
    public Connection connect(
            Connection connection, ConnectFinalization.Completed confirmed, @Nullable Long accountId) {
        requireSameInstance(connection, confirmed.instanceKey());
        return activate(
                connection,
                Cause.byAccount(
                        "OAUTH_COMPLETE",
                        "USER",
                        accountId,
                        "oauth-" + confirmed.instanceKey() + "-" + UUID.randomUUID(),
                        confirmed.displayName()),
                ConnectAuthority.CHECKED_AT_PROVIDER);
    }

    /** Connects a connection that this transaction creates. It refuses one that ended: only a person connects it again. */
    @Transactional
    public Connection connectNew(Connection connection, Cause cause) {
        return activate(connection, cause, ConnectAuthority.NONE);
    }

    private static void requireSameInstance(Connection connection, String instanceKey) {
        if (!instanceKey.equals(connection.getInstanceKey())) {
            throw new IllegalArgumentException(
                    "The provider confirmed another instance than the one of connection " + connection.getId());
        }
    }

    /**
     * Ends the connection because the workspace now uses another one. It does not wait for a running sync, which fails
     * on its own: the caller has no person who can try again.
     *
     * @return whether this call ended it
     */
    @Transactional
    public boolean replace(Connection connection, Cause cause) {
        return end(connection, cause, Ending.REPLACED, locked -> {}, locked -> {});
    }

    /**
     * Admin-initiated disconnect: the one door that refuses to uninstall out from under a running sync.
     *
     * <p>That check trades availability for tidiness. It is acceptable when an admin clicked a button and can be told
     * "retry", never for erasure or a vendor-driven uninstall.
     *
     * <p>It cannot wedge. Under the connection's lifecycle lock we first reap leases the hourly sweep
     * hasn't reached (so a job stranded by a pod crash frees the connection in minutes, not an hour —
     * the same inline reap "Sync now" already does), then request the surviving job's cancellation and
     * report it as a 409 naming that job id. The cancel request is durable even though we throw
     * ({@code noRollbackFor}), so this is a "retry in a moment", not a dead end: the runner aborts and
     * the admin's next click succeeds.
     *
     * <p>Once the fence and the state check have passed, and while the row lock is still held,
     * the strategy erases the integration's local data in this transaction. An erase failure propagates
     * and rolls everything back, leaving the connection ACTIVE with its credentials so the admin can
     * retry. Provider teardown is prepared from the stored credentials before they are cleared, but runs
     * only after the transition commits, so a rolled-back disconnect never touches the provider. It is
     * best effort: an unreachable provider must not keep an erased workspace connected.
     *
     * @param strategy absent if this instance does not run the integration. Only a kind that stores no data of its own
     *                 can end without it
     * @param admit    may refuse the connection by throwing. It sees the row under the lifecycle lock, before a running
     *                 job is asked to stop and before anything is erased
     * @return whether this call ended it
     * @throws ConnectionBusyException 409 — a sync job still holds the connection; its cancellation has
     *                                 been requested, so retrying shortly will succeed
     */
    @Transactional(noRollbackFor = ConnectionBusyException.class)
    public boolean disconnect(
            Connection connection, Cause cause, @Nullable ConnectionStrategy strategy, Consumer<Connection> admit) {
        return disconnectAdmitted(connection, cause, strategy, admit);
    }

    /** As {@link #disconnect(Connection, Cause, ConnectionStrategy, Consumer)}, for a caller with no condition. */
    @Transactional(noRollbackFor = ConnectionBusyException.class)
    public boolean disconnect(Connection connection, Cause cause, @Nullable ConnectionStrategy strategy) {
        return disconnectAdmitted(connection, cause, strategy, locked -> {});
    }

    private boolean disconnectAdmitted(
            Connection connection, Cause cause, @Nullable ConnectionStrategy strategy, Consumer<Connection> admit) {
        if (strategy != null) {
            return end(
                    connection,
                    cause,
                    Ending.DISCONNECTED,
                    admit,
                    locked -> eraseAndRecord(locked, () -> strategy.eraseLocalData(locked.toRef())));
        }
        if (tools.connectableKinds().contains(connection.getKind())) {
            throw new ConnectionModeConflictException(
                    "We could not disconnect this integration because it is turned off on this instance. "
                            + "Ask your instance operator to turn it on, then disconnect again.");
        }
        return end(connection, cause, Ending.READER_DISCONNECTED, admit, locked -> {});
    }

    /**
     * Ends the connection for a mandatory erasure, which no sync job may delay. {@code erase} runs in this transaction
     * under the lifecycle lock, before the connection loses its source authority or credentials. Its failure rolls
     * everything back.
     *
     * @return whether this call ended it
     */
    @Transactional
    public boolean disconnectForErasure(Connection connection, Cause cause, Runnable erase) {
        return end(connection, cause, Ending.ERASED, locked -> {}, locked -> eraseAndRecord(locked, erase));
    }

    /** As {@link #disconnectForErasure(Connection, Cause, Runnable)}, if another step of the caller erases the data. */
    @Transactional
    public boolean disconnectForErasure(Connection connection, Cause cause) {
        return end(connection, cause, Ending.ERASED, locked -> {}, locked -> {});
    }

    /** The erasure's fact commits with the erasure, and only an ending that erased records it. */
    private void eraseAndRecord(Connection locked, Runnable erase) {
        erase.run();
        ConnectionErasures.record(journal, locked.getId(), locked.getWorkspaceId());
    }

    /**
     * The provider no longer accepts the credential that {@code refused} names. A reconnect after that answer changes
     * the credential, so this compares it under the row lock and asks the caller to check again.
     *
     * @return whether this call ended the connection. Only then may the caller erase its data
     */
    @Transactional
    public boolean uninstallFromProvider(Connection connection, Cause cause, ConnectionGrant refused) {
        return end(connection, cause, Ending.CREDENTIAL_REFUSED, locked -> {}, locked -> {
            if (!refused.equals(locked.grant())) {
                throw new OptimisticLockingFailureException(
                        "Connection " + locked.getId() + " changed after the provider refused its credential");
            }
        });
    }

    @Override
    @Transactional
    public boolean record(
            long workspaceId,
            IntegrationKind kind,
            String instanceKey,
            String eventType,
            String correlationId,
            String detail) {
        return connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, instanceKey)
                .filter(connection -> end(
                        connection,
                        new Cause(eventType, "PROVIDER", kind.name(), correlationId, detail),
                        Ending.REMOVED_AT_PROVIDER,
                        locked -> {},
                        locked -> {}))
                .isPresent();
    }

    /** The ways to end a connection. All take the same locks in the same order. */
    private enum Ending {
        DISCONNECTED(RunningSync.REFUSES, Footprint.KEPT_UNTIL_REMOVED),
        /** The kind keeps no credential and creates nothing at the provider. */
        READER_DISCONNECTED(RunningSync.REFUSES, Footprint.RELEASED),
        ERASED(RunningSync.FAILS_ON_ITS_OWN, Footprint.RELEASED_WITH_REMOVAL),
        REMOVED_AT_PROVIDER(RunningSync.FAILS_ON_ITS_OWN, Footprint.RELEASED_WITH_REMOVAL),
        CREDENTIAL_REFUSED(RunningSync.FAILS_ON_ITS_OWN, Footprint.RELEASED),
        REPLACED(RunningSync.FAILS_ON_ITS_OWN, Footprint.RELEASED);

        private final RunningSync runningSync;
        private final Footprint footprint;

        Ending(RunningSync runningSync, Footprint footprint) {
            this.runningSync = runningSync;
            this.footprint = footprint;
        }
    }

    private enum RunningSync {
        /** The job is asked to stop, and the person tries again. */
        REFUSES,
        FAILS_ON_ITS_OWN
    }

    /** What the connection holds at the provider, and the credential that can remove it. */
    private enum Footprint {
        /** {@link ProviderTeardown} removes it at the provider with the credential, and then here. */
        KEPT_UNTIL_REMOVED,
        /** Its removal is recorded, and the credential goes now. */
        RELEASED_WITH_REMOVAL,
        RELEASED
    }

    private Connection activate(Connection requested, Cause cause, ConnectAuthority authority) {
        // An activation registers the connection's namespace, which waits for the copy fence. The fence comes before
        // the identity coordination and the connection row (ProviderSyncLocks).
        sourceNamespaces.holdBeforeConnection();
        var credential = resourceRepairs.retainedCredential(requested);
        var ref = requested.toRef();
        long seenGeneration = requested.getLifecycleGeneration();
        ConnectionConfig next = requested.getState() == IntegrationState.ACTIVE
                ? requested.getConfig()
                : requested.getConfig().withoutRegistrations();
        var identities = new ArrayList<>(resourceRepairs.resources(ref, requested.getConfig(), credential));
        identities.addAll(resourceRepairs.resources(ref, next, credential));
        resourceRepairs.requireAdoptableChange(requested, next, credential);
        Connection connection = lockCurrent(requested, identities, locked -> {});
        if (connection.getState() == IntegrationState.ACTIVE) return connection;
        requireSeen(connection, seenGeneration);
        connection.requireConnectable(authority);
        connection.detachProviderWebhook();
        sourceNamespaces.ensure(connection.getKind(), connection.getConfig());
        writeHistory(
                connection,
                connection.isNeverConnected() ? null : IntegrationState.UNINSTALLED,
                IntegrationState.ACTIVE,
                cause);
        connection.connect(authority, cause.detail());
        connection.finishProviderCredentialRetention();
        Connection saved = connectionRepository.save(connection);
        lifecycleEffects.activated(saved);
        return saved;
    }

    /**
     * @param admit may refuse the locked row, also if it already ended
     * @param beforeEnding checks or erases under the row lock, once only it can still stop the ending
     */
    private boolean end(
            Connection requested,
            Cause cause,
            Ending ending,
            Consumer<Connection> admit,
            Consumer<Connection> beforeEnding) {
        var ref = requested.toRef();
        long workspaceId = ref.workspaceId();
        long seenGeneration = requested.getLifecycleGeneration();
        List<Resource> identities =
                resourceRepairs.resources(ref, requested.getConfig(), resourceRepairs.retainedCredential(requested));
        resourceRepairs.coordinateEnding(workspaceId, identities);
        Connection connection = lockCurrent(requested, identities, admit);
        long connectionId = connection.getId();
        if (connection.getState() == IntegrationState.UNINSTALLED) {
            journal.confirmPending(
                    PrivacyJournalKind.CONNECTION_ERASED,
                    Map.of("workspaceId", workspaceId, "connectionId", connectionId));
            log.debug("Connection {} already ended, no-op", connectionId);
            return false;
        }
        requireSeen(connection, seenGeneration);
        if (ending.runningSync == RunningSync.REFUSES) {
            activeSyncJobs.requestCancelForTeardown(workspaceId, connectionId).ifPresent(activeJobId -> {
                throw new ConnectionBusyException(connectionId, activeJobId);
            });
        }
        // Reads the credential, the provider ids and the stored resources, so it comes before an erasure.
        if (ending.footprint != Footprint.RELEASED) resourceRegistrations.requestRemoval(connection);
        beforeEnding.accept(connection);
        writeHistory(connection, IntegrationState.ACTIVE, IntegrationState.UNINSTALLED, cause);
        connection.end(cause.detail());
        if (ending.footprint == Footprint.KEPT_UNTIL_REMOVED) {
            connection.requestProviderTeardown(clock.instant());
            connection.markProviderRepairCaptured();
        } else {
            connection.releaseProviderFootprint(credentialConverter);
        }
        Connection saved = connectionRepository.save(connection);
        if (ending.footprint == Footprint.KEPT_UNTIL_REMOVED) {
            eventPublisher.publishEvent(new ProviderTeardownRequested(connectionId, workspaceId));
        }
        lifecycleEffects.deactivated(saved);
        return true;
    }

    /** The row as it is now, under the lifecycle lock. The caller's instance can be stale, so it is never changed. */
    private Connection lockCurrent(Connection requested, List<Resource> identities, Consumer<Connection> admit) {
        long connectionId = requested.getId();
        long workspaceId = requested.getWorkspaceId();
        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
        connectionRepository.lockBindingGuard(connectionId, workspaceId);
        Long persistedVersion = connectionRepository
                .findLifecycleVersion(connectionId, workspaceId)
                .orElseThrow();
        Connection connection = connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
        if (!Objects.equals(connection.getVersion(), persistedVersion)) {
            Objects.requireNonNull(entityManager).refresh(connection);
        }
        // Before the comparison of provider resources: a reconnect changes those too, and the caller then has to read
        // the connection again, not send the same request again.
        admit.accept(connection);
        resourceRepairs.requireCoordinated(
                identities,
                resourceRepairs.resources(
                        connection.toRef(), connection.getConfig(), resourceRepairs.retainedCredential(connection)));
        return connection;
    }

    /** The caller decided about the lifetime that it read. A connection that ended and came back is another one. */
    private static void requireSeen(Connection connection, long seenGeneration) {
        if (connection.getLifecycleGeneration() != seenGeneration) {
            throw new OptimisticLockingFailureException(
                    "Connection " + connection.getId() + " changed its state after it was read");
        }
    }

    private void writeHistory(
            Connection connection, @Nullable IntegrationState from, IntegrationState to, Cause cause) {
        auditRepository.save(ConnectionAudit.of(connection, from, to, cause));
    }

    /**
     * Why a connection changed and who asked for it, for its history. It authorizes nothing. The correlation names the
     * delivery or request.
     */
    public record Cause(
            String eventType,
            String actorKind,
            @Nullable String actorRef,
            @Nullable String correlationId,
            @Nullable String detail,
            @Nullable Long actorAccountId) {
        public Cause {
            if (("ADMIN".equals(actorKind) || "USER".equals(actorKind)) && actorRef != null)
                throw new IllegalArgumentException("Personal actors require a typed account reference");
        }

        /** Provider and system events have no account actor. */
        public Cause(
                String eventType,
                String actorKind,
                @Nullable String actorRef,
                @Nullable String correlationId,
                @Nullable String detail) {
            this(eventType, actorKind, actorRef, correlationId, detail, null);
        }

        /** An admin gave the connection a new credential in place of the one that it used. */
        public static Cause credentialReplaced(long connectionId, @Nullable Long accountId) {
            return byAccount(
                    "CREDENTIAL_REPLACED",
                    "ADMIN",
                    accountId,
                    "credential-" + connectionId + "-" + UUID.randomUUID(),
                    "An admin replaced the credential");
        }

        public static Cause byAccount(
                String eventType,
                String actorKind,
                @Nullable Long accountId,
                @Nullable String correlationId,
                @Nullable String detail) {
            return new Cause(eventType, actorKind, null, correlationId, detail, accountId);
        }
    }
}
