package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.repair.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
    private final ConnectionResources resources;
    private final ProviderResourceRepairs resourceRepairs;
    private final ProviderResourceRegistrations resourceRegistrations;
    private final ConnectionErasures erasures;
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
            ConnectionResources resources,
            ProviderResourceRepairs resourceRepairs,
            ProviderResourceRegistrations resourceRegistrations,
            ConnectionErasures erasures,
            ProviderNames.Registered tools) {
        this.connectionRepository = connectionRepository;
        this.auditRepository = auditRepository;
        this.credentialConverter = credentialConverter;
        this.eventPublisher = eventPublisher;
        this.activeSyncJobs = activeSyncJobs;
        this.sourceNamespaces = sourceNamespaces;
        this.clock = clock;
        this.resources = resources;
        this.resourceRepairs = resourceRepairs;
        this.resourceRegistrations = resourceRegistrations;
        this.erasures = erasures;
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
                        "oauth-" + connection.getId() + "-" + UUID.randomUUID(),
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
        return end(connection, cause, Ending.REPLACED, locked -> {}, locked -> {}, null);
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
     * <p>This is the first of two steps, and no other module's rows can fail it. It ends the access, prepares the
     * provider teardown from the stored credentials and makes the erasure due. {@link ConnectionDataSweeper} then erases
     * in a second transaction, and again after a failure. Both the erasure and the teardown run only after this commits,
     * so a rolled-back disconnect erases nothing and never touches the provider.
     *
     * <p>A connection that ended before and whose data waits for its date becomes due now. A repeat changes nothing.
     *
     * @param strategy absent if this instance does not run the integration. Only a kind that stores no data of its own
     *                 can end without it
     * @param admit    may refuse the connection by throwing. It sees the row under the lifecycle lock, before a running
     *                 job is asked to stop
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
            return end(connection, cause, Ending.DISCONNECTED, admit, locked -> {}, clock.instant());
        }
        if (tools.connectableKinds().contains(connection.getKind())) {
            throw new ConnectionModeConflictException(
                    "We could not disconnect this integration because it is turned off on this instance. "
                            + "Ask your instance operator to turn it on, then disconnect again.");
        }
        return end(connection, cause, Ending.READER_DISCONNECTED, admit, locked -> {}, null);
    }

    /**
     * Ends the connection for a workspace purge or a recovery, which repeat until they succeed. {@code erase} runs in
     * this one transaction under the lifecycle lock, and no sync job may delay it. Its failure rolls everything back. A
     * connection that ended before and whose data is still stored is erased too.
     *
     * @return whether this call ended it
     */
    @Transactional
    public boolean disconnectForErasure(Connection connection, Cause cause, Runnable erase) {
        return disconnectAndErase(connection, cause, erase);
    }

    private boolean disconnectAndErase(Connection connection, Cause cause, Runnable erase) {
        if (end(connection, cause, Ending.ERASED, locked -> {}, locked -> erase.run(), null)) return true;
        // The call above refreshed the row and holds its lock.
        Connection ended = ended(connection);
        if (ended.getEraseAfter() != null) {
            erase.run();
            writeHistory(ended, IntegrationState.UNINSTALLED, IntegrationState.UNINSTALLED, cause);
            ended.finishErasure();
            connectionRepository.save(ended);
        }
        return false;
    }

    /**
     * As {@link #disconnectForErasure(Connection, Cause, Runnable)}, if another step of the caller erases the data. The
     * connection keeps no date, so no later pass erases or records anything for it.
     */
    @Transactional
    public boolean disconnectForErasure(Connection connection, Cause cause) {
        return disconnectAndErase(connection, cause, () -> {});
    }

    /**
     * The provider no longer accepts the credential that {@code refused} names. A reconnect after that answer changes
     * the credential, so this compares it under the row lock and asks the caller to check again. The credential goes now,
     * and the local data stays until {@code eraseAfter}.
     *
     * @return whether this call ended the connection
     */
    @Transactional
    public boolean uninstallFromProvider(
            Connection connection, Cause cause, ConnectionGrant refused, Instant eraseAfter) {
        return end(
                connection,
                cause,
                Ending.CREDENTIAL_REFUSED,
                locked -> {},
                locked -> {
                    if (!refused.equals(locked.grant())) {
                        throw new OptimisticLockingFailureException(
                                "Connection " + locked.getId() + " changed after the provider refused its credential");
                    }
                },
                eraseAfter);
    }

    /**
     * Ends again a connection that had ended before a database restore brought it back. A restored row whose data still
     * waits takes this date. A row that ended without a date has no data that waits, so it stays as it is.
     *
     * @param removalOwed whether the end also has to remove what the connection installed at the provider. The restored
     *                    credential stays only for that, as after a disconnect. Otherwise it goes now
     * @return whether it changed the connection
     */
    @Transactional
    public boolean endAgain(Connection restored, Cause cause, Instant eraseAfter, boolean removalOwed) {
        Ending ending = removalOwed ? Ending.DISCONNECTED_BEFORE_RESTORE : Ending.CREDENTIAL_REFUSED;
        if (end(restored, cause, ending, locked -> {}, locked -> {}, eraseAfter)) return true;
        Connection waiting = ended(restored);
        Instant stored = waiting.getEraseAfter();
        if (stored == null || stored.equals(eraseAfter)) return false;
        waiting.keepDataUntil(eraseAfter);
        connectionRepository.save(waiting);
        return true;
    }

    /**
     * An admin had connected the connection again before a database restore brought it back as ended. Its data waits until
     * {@code eraseAfter} at the earliest, so an admin can connect it again. A connection that did not end, or whose data
     * does not wait, stays as it is.
     *
     * @return whether it changed the date
     */
    @Transactional
    public boolean keepAgain(Connection restored, Instant eraseAfter) {
        connectionRepository.acquireLifecycleLock(restored.getId(), restored.getWorkspaceId());
        Connection waiting = ended(restored);
        Instant stored = waiting.getEraseAfter();
        if (stored == null || !stored.isBefore(eraseAfter)) return false;
        waiting.keepDataUntil(eraseAfter);
        connectionRepository.save(waiting);
        return true;
    }

    private Connection ended(Connection connection) {
        return connectionRepository
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow(() -> new EntityNotFoundException("Connection", connection.getId()));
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
                        locked -> {},
                        null))
                .isPresent();
    }

    /** The ways to end a connection. All take the same locks in the same order. */
    private enum Ending {
        DISCONNECTED(RunningSync.REFUSES, Footprint.KEPT_UNTIL_REMOVED),
        /** A sync that the backup shows as running does not run any more, so nothing waits for it. */
        DISCONNECTED_BEFORE_RESTORE(RunningSync.FAILS_ON_ITS_OWN, Footprint.KEPT_UNTIL_REMOVED),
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
        var credential = resources.retainedCredential(requested);
        long seenGeneration = requested.getLifecycleGeneration();
        var identities = resources.held(requested, credential);
        resourceRepairs.requireAdoptableChange(requested, requested.getConfig(), credential);
        Connection connection = lockCurrent(requested, identities, locked -> {});
        if (connection.getState() == IntegrationState.ACTIVE) return connection;
        requireSeen(connection, seenGeneration);
        connection.requireConnectable(authority);
        requireNothingToErase(connection.getWorkspaceId(), connection.getKind(), connection.getInstanceKey());
        resourceRegistrations.forgetHooks(connection);
        sourceNamespaces.ensure(connection.getKind(), connection.getConfig());
        writeHistory(
                connection,
                connection.isNeverConnected() ? null : IntegrationState.UNINSTALLED,
                IntegrationState.ACTIVE,
                cause);
        if (connection.getEraseAfter() != null) erasures.recordKept(connection.getWorkspaceId(), connection.getId());
        // The column keeps microseconds, and an event is compared with the stored value.
        connection.connect(authority, clock.instant().truncatedTo(ChronoUnit.MICROS));
        connection.finishProviderCredentialRetention();
        Connection saved = connectionRepository.save(connection);
        lifecycleEffects.activated(saved);
        return saved;
    }

    /**
     * @param admit may refuse the locked row, also if it already ended
     * @param beforeEnding checks or erases under the row lock, once only it can still stop the ending
     * @param eraseAfter when a later transaction may erase the local data; null if this ending leaves none to erase
     */
    private boolean end(
            Connection requested,
            Cause cause,
            Ending ending,
            Consumer<Connection> admit,
            Consumer<Connection> beforeEnding,
            @Nullable Instant eraseAfter) {
        long workspaceId = requested.getWorkspaceId();
        long seenGeneration = requested.getLifecycleGeneration();
        List<Resource> identities = resources.held(requested);
        resourceRepairs.coordinateEnding(workspaceId, identities);
        Connection connection = lockCurrent(requested, identities, admit);
        long connectionId = connection.getId();
        if (connection.getState() == IntegrationState.UNINSTALLED) {
            if (ending == Ending.DISCONNECTED) eraseSooner(connection, cause, Objects.requireNonNull(eraseAfter));
            if (connection.getEraseAfter() == null) erasures.confirmPending(workspaceId, connectionId);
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
        connection.end();
        if (eraseAfter != null) connection.keepDataUntil(eraseAfter);
        if (ending.footprint == Footprint.KEPT_UNTIL_REMOVED) {
            connection.requestProviderTeardown(clock.instant());
            connection.markProviderRepairCaptured();
        } else {
            resourceRegistrations.forgetHooks(connection);
            connection.releaseProviderFootprint(credentialConverter);
        }
        Connection saved = connectionRepository.save(connection);
        if (eraseAfter != null) {
            erasures.recordEnd(workspaceId, connectionId, eraseAfter, ending.footprint != Footprint.RELEASED);
            eventPublisher.publishEvent(
                    new ConnectionLifecycleEvent.Removed(connectionId, workspaceId, saved.getKind()));
        }
        if (ending.footprint == Footprint.KEPT_UNTIL_REMOVED) {
            eventPublisher.publishEvent(new ProviderTeardownRequested(connectionId, workspaceId));
        }
        lifecycleEffects.deactivated(saved);
        return true;
    }

    /** An admin does not wait for the date of a connection that its provider removed. */
    private void eraseSooner(Connection ended, Cause cause, Instant now) {
        Instant eraseAfter = ended.getEraseAfter();
        if (eraseAfter == null || !eraseAfter.isAfter(now)) return;
        writeHistory(ended, IntegrationState.UNINSTALLED, IntegrationState.UNINSTALLED, cause);
        ended.keepDataUntil(now);
        erasures.recordEnd(ended.getWorkspaceId(), ended.getId(), now, false);
        connectionRepository.save(ended);
    }

    /**
     * The owners erase by workspace, so data that waits for its erasure blocks a new connection of the same family. The
     * same instance keeps its data when it returns before the date.
     *
     * @throws ConnectionDataKeptException while such data is stored
     */
    public void requireNothingToErase(long workspaceId, IntegrationKind kind, @Nullable String instanceKey) {
        Instant now = clock.instant();
        for (Connection ended : connectionRepository.findByWorkspaceId(workspaceId)) {
            Instant eraseAfter = ended.getEraseAfter();
            if (eraseAfter == null || ended.getKind().family() != kind.family()) continue;
            if (!eraseAfter.isAfter(now)) throw ConnectionDataKeptException.erasing();
            if (ended.getKind() != kind || !Objects.equals(ended.getInstanceKey(), instanceKey))
                throw ConnectionDataKeptException.otherInstance();
        }
    }

    /** The row as it is now, under the lifecycle lock. The caller's instance can be stale, so it is never changed. */
    private Connection lockCurrent(Connection requested, List<Resource> identities, Consumer<Connection> admit) {
        long connectionId = requested.getId();
        long workspaceId = requested.getWorkspaceId();
        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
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
        resourceRepairs.requireCoordinated(identities, resources.held(connection));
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
