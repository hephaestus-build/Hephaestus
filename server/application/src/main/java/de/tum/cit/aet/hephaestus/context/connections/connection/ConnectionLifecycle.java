package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife.ChangedSinceRead;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife.Connect;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife.End;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife.Ending;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife.KeptData;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Connects and ends a connection. {@link #activate} and {@link #end} own the order: the locks, the checks, the erasure,
 * the history entry and the state. {@link ConnectionLife} decides what a call does.
 */
@Component
public class ConnectionLifecycle implements ProviderUninstalls {
    private static final Logger log = LoggerFactory.getLogger(ConnectionLifecycle.class);

    private final ConnectionRepository connectionRepository;
    private final ConnectionChangeLogWriter history;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher eventPublisher;
    private final SourceProviderNamespaces sourceNamespaces;
    private final IntegrationCatalog tools;
    private final Clock clock;
    private final ConnectionResources resources;
    private final ProviderResourceAdoption adoption;
    private final ProviderResourceRegistrations resourceRegistrations;
    private final ConnectionErasures erasures;
    private final MemberConnections memberConnections;
    private final OwnerScope owners;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ConnectionLifecycle(
            ConnectionRepository connectionRepository,
            ConnectionChangeLogWriter history,
            CredentialBundleConverter credentialConverter,
            ApplicationEventPublisher eventPublisher,
            SourceProviderNamespaces sourceNamespaces,
            Clock clock,
            ConnectionResources resources,
            ProviderResourceAdoption adoption,
            ProviderResourceRegistrations resourceRegistrations,
            ConnectionErasures erasures,
            IntegrationCatalog tools,
            MemberConnections memberConnections,
            OwnerScope owners) {
        this.connectionRepository = connectionRepository;
        this.history = history;
        this.credentialConverter = credentialConverter;
        this.eventPublisher = eventPublisher;
        this.sourceNamespaces = sourceNamespaces;
        this.clock = clock;
        this.resources = resources;
        this.adoption = adoption;
        this.resourceRegistrations = resourceRegistrations;
        this.erasures = erasures;
        this.tools = tools;
        this.memberConnections = memberConnections;
        this.owners = owners;
    }

    /** The database checks the app and server together, including the first disconnected row. */
    @Transactional
    public void bindApp(Connection connection) {
        bindAppServer(connection);
    }

    private void bindAppServer(Connection connection) {
        if (connection.getAppId() == null) return;
        long server = sourceNamespaces.appServer(connection);
        if (connection.getServerId() != null && !Long.valueOf(server).equals(connection.getServerId()))
            throw new IllegalStateException("The app belongs to a different server.");
        connection.bindServer(server);
    }

    /**
     * Connects with a credential that the strategy checked. The result of that check is the authority to connect a
     * connection again that ended, so it must be about the account of {@code connection}.
     */
    @Transactional
    public Connection connect(Connection connection, CheckedConnect checked, @Nullable Long accountId) {
        switch (checked) {
            case CheckedConnect.Install install ->
                connection.requireAccount(install.config().providerAccountId());
            case CheckedConnect.ReconnectSource reconnect -> {
                if (reconnect.connectionId() != connection.getId())
                    throw new IllegalArgumentException("The provider confirmed connection " + reconnect.connectionId()
                            + ", not connection " + connection.getId());
            }
        }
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

    /** As {@link #connect(Connection, CheckedConnect, Long)}, after the person came back from the provider. */
    @Transactional
    public Connection connect(
            Connection connection, ConnectFinalization.Completed confirmed, @Nullable Long accountId) {
        connection.requireAccount(confirmed.providerAccountId());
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

    /**
     * Ends the connection because the workspace now uses another one to the same account. The people of the connection
     * stay members through the other one.
     *
     * @param by the connection that takes its place
     * @return whether this call ended it
     */
    @Transactional
    public boolean replace(Connection connection, Cause cause, long by) {
        return end(
                connection,
                cause,
                new Ending.Replaced(),
                locked -> {},
                locked -> memberConnections.replace(locked.getWorkspaceId(), locked.getId(), by));
    }

    /**
     * An admin's disconnect. A running sync or review never refuses it. The end waits for a write that either has
     * begun and stops both. It refuses every later write of the sync and every later result of the reviews.
     *
     * <p>This is the first of two steps, and no erasure of another module can fail it. It ends the access, prepares the
     * removal at a provider from the stored credentials and makes the erasure due. {@link ConnectionDataSweeper} then runs
     * one owner of the data per transaction and retries after a failure. Both the erasure and the removal run only after
     * this commits, so a rolled-back disconnect erases nothing and never touches the provider.
     *
     * <p>A connection that ended before and whose data waits for its date becomes due now. A repeat changes nothing.
     *
     * @param strategy absent if this instance does not run the integration. A withdrawn tool can still end
     *                 and must still erase its local data.
     * @param admit    may refuse the connection by throwing. It sees the row under the lifecycle lock
     * @return whether this call ended it
     */
    @Transactional
    public boolean disconnect(
            Connection connection, Cause cause, @Nullable ConnectionStrategy strategy, Consumer<Connection> admit) {
        return disconnectAdmitted(connection, cause, strategy, admit);
    }

    /** As {@link #disconnect(Connection, Cause, ConnectionStrategy, Consumer)}, for a caller with no condition. */
    @Transactional
    public boolean disconnect(Connection connection, Cause cause, @Nullable ConnectionStrategy strategy) {
        return disconnectAdmitted(connection, cause, strategy, locked -> {});
    }

    private boolean disconnectAdmitted(
            Connection connection, Cause cause, @Nullable ConnectionStrategy strategy, Consumer<Connection> admit) {
        boolean connectable = tools.connectableKinds().contains(connection.getKind());
        Ending ending = ConnectionLife.disconnect(strategy != null, connectable, clock.instant())
                .orElseThrow(() -> new ConnectionModeConflictException(
                        "We could not disconnect this integration because it is turned off on this instance. "
                                + "Ask your instance operator to turn it on, then disconnect again."));
        return end(connection, cause, ending, admit, locked -> {});
    }

    /**
     * Ends the connection for a workspace purge or a recovery, which repeat until they succeed. {@code erase} runs in
     * this one transaction under the lifecycle lock. Its failure rolls everything back. A
     * connection that ended before and whose data is still stored is erased too. The connection keeps no date, so no
     * later pass erases or records anything for it.
     *
     * @param erase does nothing if another step of the caller erases the data
     * @return whether this call ended it
     */
    @Transactional
    public boolean disconnectForErasure(Connection connection, Cause cause, Runnable erase) {
        if (end(connection, cause, new Ending.Erased(), locked -> {}, locked -> erase.run())) return true;
        // The call above refreshed the row and holds its lock.
        Connection ended = stored(connection.getWorkspaceId(), connection.getId());
        if (ended.life().dataWaits()) {
            erase.run();
            // An erasure can clear the persistence context, and then the instance from before it is detached.
            Connection erased = stored(connection.getWorkspaceId(), connection.getId());
            history.record(erased, ConnectionState.DISCONNECTED, ConnectionState.DISCONNECTED, cause);
            erased.finishErasure();
            connectionRepository.save(erased);
        }
        return false;
    }

    @Override
    @Transactional
    public boolean recordRefusedCredential(
            long workspaceId, ConnectionFencingToken refused, Report report, Instant eraseAfter) {
        Connection connection = stored(workspaceId, refused.connectionId());
        var cause = new Cause(
                report.eventType(),
                connection.getKind().name(),
                connection.getProviderAccountId(),
                report.correlationId(),
                report.detail());
        return end(connection, cause, new Ending.CredentialRefused(eraseAfter), locked -> {}, locked -> {
            if (!refused.equals(locked.fencingToken())) {
                throw new OptimisticLockingFailureException(
                        "Connection " + locked.getId() + " changed after the provider refused its credential");
            }
        });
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
        Ending ending = ConnectionLife.endAgain(eraseAfter, removalOwed);
        if (end(restored, cause, ending, locked -> {}, locked -> {})) return true;
        Connection waiting = stored(restored.getWorkspaceId(), restored.getId());
        if (!ConnectionLife.takesDateOfItsEnd(waiting.life(), eraseAfter)) return false;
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
        Connection waiting = stored(restored.getWorkspaceId(), restored.getId());
        if (!ConnectionLife.staysLonger(waiting.life(), eraseAfter)) return false;
        waiting.keepDataUntil(eraseAfter);
        connectionRepository.save(waiting);
        return true;
    }

    private Connection stored(long workspaceId, long connectionId) {
        return connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
    }

    @Override
    @Transactional
    public boolean record(
            long workspaceId,
            IntegrationKind kind,
            long connectionId,
            String providerAccountId,
            String eventType,
            String correlationId,
            String detail) {
        return connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(c -> kind.equals(c.getKind()) && providerAccountId.equals(c.getProviderAccountId()))
                .filter(connection -> end(
                        connection,
                        new Cause(eventType, "PROVIDER", kind.name(), correlationId, detail),
                        new Ending.RemovedAtProvider(),
                        locked -> {},
                        locked -> {}))
                .isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordUnconfirmed(long workspaceId, long connectionId, String detail) {
        history.recordSystemEvent(workspaceId, connectionId, "REMOVAL_NOT_CONFIRMED", detail);
    }

    private Connection activate(Connection requested, Cause cause, ConnectAuthority authority) {
        // An activation registers the connection's namespace, which waits for the copy fence. The fence comes before
        // the identity coordination and the connection row (ProviderSyncLocks).
        sourceNamespaces.holdBeforeConnection();
        var credential = resources.retainedCredential(requested);
        long seenGeneration = requested.getLifecycleGeneration();
        var identities = resources.held(requested, credential);
        adoption.requireAdoptableChange(requested, requested.getConfig(), credential);
        Connection connection = lockCurrent(requested, identities, locked -> {});
        boolean checked = authority == ConnectAuthority.CHECKED_AT_PROVIDER;
        return switch (ConnectionLife.connect(connection.life(), seenGeneration, checked)) {
            case Connect.AlreadyActive _ -> connection;
            case ChangedSinceRead _ -> throw changedSinceRead(connection);
            case Connect.NeedsCheck _ ->
                throw new IllegalStateException("Connection " + connection.getId() + " cannot change from "
                        + connection.getState() + " to ACTIVE.");
            case Connect.Start start -> start(connection, cause, start);
        };
    }

    private Connection start(Connection connection, Cause cause, Connect.Start start) {
        // A token need not name an account. Check the locked row before it can reclaim a partial erasure.
        if (ConnectionLife.isDue(connection.getEraseAfter(), clock.instant()))
            throw ConnectionDataKeptException.erasing();
        requireNothingToErase(connection.getWorkspaceId(), connection.getKind(), connection.getProviderAccountId());
        resourceRegistrations.forgetHooks(connection);
        if (connection.getAppId() == null)
            connection.bindServer(sourceNamespaces.ensure(connection.getKind(), connection.getConfig()));
        else bindAppServer(connection);
        history.record(connection, start.again() ? ConnectionState.DISCONNECTED : null, ConnectionState.ACTIVE, cause);
        if (start.keepsData()) erasures.recordKept(connection.getWorkspaceId(), connection.getId());
        // The column keeps microseconds, and an event is compared with the stored value.
        connection.connect(clock.instant().truncatedTo(ChronoUnit.MICROS));
        connection.finishProviderCredentialRetention();
        Connection saved = connectionRepository.save(connection);
        // Inside the transaction of the change, so a rollback drops the event.
        eventPublisher.publishEvent(
                new ConnectionLifecycleEvent.Activated(saved.getId(), saved.getWorkspaceId(), saved.getKind()));
        eventPublisher.publishEvent(saved.accessRestored(true, saved.getActivatedAt()));
        return saved;
    }

    /**
     * Every ending takes the same locks in the same order.
     *
     * @param admit may refuse the locked row, also if it already ended
     * @param beforeEnding checks or erases under the row lock, once only it can still stop the ending
     */
    private boolean end(
            Connection requested,
            Cause cause,
            Ending ending,
            Consumer<Connection> admit,
            Consumer<Connection> beforeEnding) {
        long workspaceId = requested.getWorkspaceId();
        long seenGeneration = requested.getLifecycleGeneration();
        List<ProviderResource> identities = resources.held(requested);
        adoption.coordinateEnding(workspaceId, identities);
        Connection connection = lockCurrent(requested, identities, admit);
        return switch (ConnectionLife.end(connection.life(), seenGeneration, ending)) {
            case End.AlreadyEnded ended -> {
                if (ended.eraseSooner() != null) eraseSooner(connection, cause, ended.eraseSooner());
                if (ended.confirmErasure()) erasures.confirmPending(workspaceId, connection.getId());
                log.debug("Connection {} already ended, no-op", connection.getId());
                yield false;
            }
            case ChangedSinceRead _ -> throw changedSinceRead(connection);
            case End.Finish finish -> {
                // Under the workspace row that coordinateEnding locked. A purge deletes the memberships itself, and a
                // replacement moves them.
                if (!(ending instanceof Ending.Erased) && !(ending instanceof Ending.Replaced))
                    memberConnections.release(workspaceId, connection.getId());
                finish(connection, cause, finish, beforeEnding);
                yield true;
            }
        };
    }

    private void finish(Connection locked, Cause cause, End.Finish finish, Consumer<Connection> beforeEnding) {
        long workspaceId = locked.getWorkspaceId();
        long connectionId = locked.getId();
        // Reads the credential, the provider ids and the stored resources, so it comes before an erasure.
        if (finish.removeAtProvider()) resourceRegistrations.requestRemoval(locked);
        beforeEnding.accept(locked);
        // An erasure can clear the persistence context, and then the locked instance is detached.
        Connection connection = stored(workspaceId, connectionId);
        history.record(connection, ConnectionState.ACTIVE, ConnectionState.DISCONNECTED, cause);
        connection.end();
        Instant eraseAfter = finish.eraseAfter();
        if (eraseAfter != null) connection.keepDataUntil(eraseAfter);
        resourceRegistrations.forgetHooks(connection);
        if (finish.keepCredential()) {
            connection.requestProviderResourceCleanup(clock.instant());
            connection.markProviderOperationCaptured();
        } else {
            connection.releaseProviderFootprint(credentialConverter);
        }
        Connection saved = connectionRepository.save(connection);
        if (eraseAfter != null) erasures.recordEnd(workspaceId, connectionId, eraseAfter, finish.removeAtProvider());
        if (finish.keepCredential())
            eventPublisher.publishEvent(new ConnectionProviderResourceCleanupRequested(connectionId, workspaceId));
        // An uninstall or an installation that replaces this one comes without the workspace of a request. An
        // integration
        // withdraws its copies in this transaction.
        owners.keepWorkspaceJob(workspaceId);
        eventPublisher.publishEvent(new ConnectionLifecycleEvent.Deactivated(
                connectionId, workspaceId, saved.getKind(), saved.getLifecycleGeneration(), finish.accessEnded()));
    }

    private void eraseSooner(Connection ended, Cause cause, Instant now) {
        history.record(ended, ConnectionState.DISCONNECTED, ConnectionState.DISCONNECTED, cause);
        ended.keepDataUntil(now);
        erasures.recordEnd(ended.getWorkspaceId(), ended.getId(), now, false);
        connectionRepository.save(ended);
    }

    /** A callback can check workspace-wide data before it knows the row. Other tools check their row at activation. */
    public void requireNothingToErase(long workspaceId, IntegrationKind kind, @Nullable String providerAccountId) {
        if (tools.storesDataByConnection(kind)) return;
        var kept = connectionRepository.findKeptData(workspaceId).stream()
                .filter(data -> data.kind().equals(kind))
                .map(data -> new KeptData(data.providerAccountId(), data.eraseAfter()))
                .toList();
        switch (ConnectionLife.besideKeptData(kept, providerAccountId, clock.instant())) {
            case FREE -> {}
            case ERASING -> throw ConnectionDataKeptException.erasing();
            case OTHER_ACCOUNT -> throw ConnectionDataKeptException.otherInstance();
        }
    }

    /** The row as it is now, under the lifecycle lock. The caller's instance can be stale, so it is never changed. */
    private Connection lockCurrent(
            Connection requested, List<ProviderResource> identities, Consumer<Connection> admit) {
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
        adoption.requireCoordinated(identities, resources.held(connection));
        return connection;
    }

    private static OptimisticLockingFailureException changedSinceRead(Connection connection) {
        return new OptimisticLockingFailureException(
                "Connection " + connection.getId() + " changed its state after it was read");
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
