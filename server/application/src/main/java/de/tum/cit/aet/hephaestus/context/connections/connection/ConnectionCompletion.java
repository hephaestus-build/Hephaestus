package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.persistence.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores what a person approved at a provider: finds or creates the connection of the verified instance, stores its
 * credential and activates it, in one transaction. {@link ConnectionLifecycle} owns the change of the state.
 */
@Service
@ConditionalOnServerRole
public class ConnectionCompletion {

    private static final Logger log = LoggerFactory.getLogger(ConnectionCompletion.class);

    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderResourceRegistrations registrations;
    private final SourceProviderNamespaces sourceNamespaces;
    private final Workspaces workspaces;
    private final WorkspaceRoots workspaceRoots;
    private final MemberLocks memberLocks;
    private final StoreCredential storedCredentials;
    private final ConnectedElsewhere connectedElsewhere;
    private final ConnectAttempts attempts;
    private final TransactionTemplate transactionTemplate;
    private final Map<IntegrationKind, RedirectConnectionStrategy> strategies;

    public String workspaceSlug(long workspaceId) {
        return workspaces
                .find(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId))
                .slug();
    }

    public ConnectionCompletion(
            ConnectionRepository connectionRepository,
            ConnectionLifecycle connectionLifecycle,
            Workspaces workspaces,
            WorkspaceRoots workspaceRoots,
            MemberLocks memberLocks,
            StoreCredential storedCredentials,
            ConnectedElsewhere connectedElsewhere,
            ConnectAttempts attempts,
            PlatformTransactionManager transactionManager,
            ProviderResourceRegistrations registrations,
            SourceProviderNamespaces sourceNamespaces,
            List<RedirectConnectionStrategy> strategies) {
        this.strategies = strategies.stream()
                .collect(Collectors.toUnmodifiableMap(RedirectConnectionStrategy::kind, Function.identity()));
        this.registrations = registrations;
        this.sourceNamespaces = sourceNamespaces;
        this.connectionRepository = connectionRepository;
        this.connectionLifecycle = connectionLifecycle;
        this.workspaces = workspaces;
        this.workspaceRoots = workspaceRoots;
        this.memberLocks = memberLocks;
        this.storedCredentials = storedCredentials;
        this.connectedElsewhere = connectedElsewhere;
        this.attempts = attempts;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Refuses an account that may no longer connect tools here, before the provider issues a token. The completion asks
     * again under the same locks.
     */
    @Transactional
    public void requireAdmin(ConnectAttempt attempt) {
        holdAdmin(attempt.workspaceId(), attempt.actorAccountId());
    }

    /**
     * Notes what the workspace has now, for an admin who brings an account of the provider without a stored state. The
     * completion then refuses the attempt if the connections of the tool changed meanwhile, as it does for a state.
     */
    @Transactional
    public ConnectAttempt begin(long workspaceId, IntegrationKind kind, long actorAccountId) {
        holdAdmin(workspaceId, actorAccountId);
        return attempts.start(workspaceId, kind, Instant.now(), actorAccountId);
    }

    /** Locks the workspace, then the account. A removed workspace, which may have no connection to show it, is refused. */
    private void holdAdmin(long workspaceId, long actorAccountId) {
        workspaceRoots.beginConnection(workspaceId);
        ConnectionAdminService.requireAdmin(memberLocks.holdAdmin(workspaceId, actorAccountId));
    }

    private RedirectConnectionStrategy strategy(IntegrationKind kind) {
        RedirectConnectionStrategy strategy = strategies.get(kind);
        if (strategy == null) throw new IllegalStateException("No callback serves connections of kind " + kind);
        return strategy;
    }

    /**
     * The connection that the person reconnects, or null for a first connection. Both only while the attempt counts.
     *
     * @throws MaintenanceInProgressException while a database migration runs, before the code of the provider is used
     */
    @Transactional(readOnly = true)
    public @Nullable Connection findAttemptConnection(ConnectAttempt attempt) {
        registrations.requireNoMigration();
        return attempts.reconnected(attempt);
    }

    /**
     * Completes a first connection. The row that holds the verified instance is connected again, or else the workspace
     * gets a new one.
     */
    public Connection completeFirstConnection(ConnectAttempt attempt, ConnectFinalization.Completed completed) {
        RedirectConnectionStrategy strategy = strategy(attempt.kind());
        return complete(
                strategy,
                attempt.workspaceId(),
                completed,
                attempt.actorAccountId(),
                () -> firstConnection(strategy, attempt, completed));
    }

    /**
     * An attempt can refresh the instance that is active now. It cannot connect one that ended after the person started,
     * and no other instance either.
     */
    private Connection firstConnection(
            RedirectConnectionStrategy strategy, ConnectAttempt attempt, ConnectFinalization.Completed completed) {
        var sameKind = attempts.ofKind(attempt.workspaceId(), attempt.kind());
        String providerAccountId = completed.providerAccountId();
        var matches = sameKind.stream()
                .filter(connection -> providerAccountId.equals(connection.getProviderAccountId()))
                .toList();
        if (matches.size() > 1) throw new IllegalStateException("The provider account matches several connections");
        Optional<Connection> known = ConnectionRepository.unique(matches);
        if (ConnectAttempts.selectsInstallation(attempt.kind())
                || known.isEmpty()
                || known.get().getState() != ConnectionState.ACTIVE)
            ConnectAttempts.requireUnchanged(attempt, sameKind);
        return known.orElseGet(() -> {
            connectedElsewhere
                    .refusal(strategy, attempt.workspaceId(), providerAccountId)
                    .ifPresent(conflict -> {
                        throw new InstanceConnectedElsewhereException(conflict, null);
                    });
            return create(attempt.workspaceId(), strategy.kind(), Objects.requireNonNull(completed.config()));
        });
    }

    /**
     * Finalize the successful OAuth flow of a connection that the attempt named: stamp display_name,
     * store the credential, and activate it with an audit row attributed to {@code actorAccountId}.
     *
     * <p>Throws {@link ConnectionDataKeptException} if this workspace still stores the data of another removed
     * instance, {@link InstanceConnectedElsewhereException} if another workspace holds the verified instance, and
     * {@link IllegalStateException} if the workspace was connected in the meantime. The controller translates each into
     * HTTP 409. Throws {@link AccessForbiddenException} if the account may no longer connect tools in the workspace.
     */
    public Connection completeConnection(
            Connection named, ConnectFinalization.Completed completed, long actorAccountId) {
        return complete(strategy(named.getKind()), named.getWorkspaceId(), completed, actorAccountId, () -> named);
    }

    private Connection complete(
            RedirectConnectionStrategy strategy,
            long workspaceId,
            ConnectFinalization.Completed completed,
            long actorAccountId,
            Supplier<Connection> chosen) {
        try {
            return Objects.requireNonNull(transactionTemplate.execute(
                    status -> completeLocked(strategy, workspaceId, completed, actorAccountId, chosen)));
        } catch (RuntimeException rejected) {
            // The provider keeps what the person approved, and the next attempt takes it over. So nothing is removed
            // there.
            throw completionFailure(strategy, workspaceId, completed, rejected);
        }
    }

    private RuntimeException completionFailure(
            RedirectConnectionStrategy strategy,
            long workspaceId,
            ConnectFinalization.Completed completed,
            RuntimeException rejected) {
        if (!(rejected instanceof DataIntegrityViolationException taken)
                || !DataIntegrityViolationConstraints.isDuplicateIn(taken, "connection")) return rejected;
        // Two connections at once: the one that commits first decides.
        try {
            return connectedElsewhere
                    .refusal(strategy, workspaceId, completed.providerAccountId())
                    .<RuntimeException>map(conflict -> new InstanceConnectedElsewhereException(conflict, taken))
                    .orElseGet(() -> new IllegalStateException("The workspace was connected in the meantime.", taken));
        } catch (RuntimeException unavailable) {
            taken.addSuppressed(unavailable);
            return taken;
        }
    }

    private Connection completeLocked(
            RedirectConnectionStrategy strategy,
            long workspaceId,
            ConnectFinalization.Completed completed,
            long actorAccountId,
            Supplier<Connection> chosen) {
        // The activation waits for the copy fence, which comes before the connection row.
        sourceNamespaces.holdBeforeConnection();
        Connection connection = strategy.complete(workspaceId, completed, () -> {
            Connection stored = store(strategy, workspaceId, completed, actorAccountId, chosen);
            return connectionLifecycle.connect(stored, completed, actorAccountId);
        });
        log.info(
                "OAuth complete: kind={} workspace={} connection={} providerAccountId={} actor={}",
                connection.getKind(),
                workspaceId,
                connection.getId(),
                sanitizeForLog(completed.providerAccountId()),
                actorAccountId);
        return connection;
    }

    private Connection store(
            RedirectConnectionStrategy strategy,
            long workspaceId,
            ConnectFinalization.Completed completed,
            long actorAccountId,
            Supplier<Connection> chosen) {
        // The role was checked when the person started, and it can have changed since.
        holdAdmin(workspaceId, actorAccountId);
        Connection row = chosen.get();
        Connection current = registrations.prepareCredentialCompletion(
                row, completed.config() == null ? row.getConfig() : completed.config(), completed.credentials());
        Connection connection = resolveCompletionTarget(strategy, current, completed);
        var app = connection.getAppId();
        applyVendorMetadata(strategy, connection, completed);
        if (!Objects.equals(app, connection.getAppId())) connectionLifecycle.bindApp(connection);
        return storedCredentials.store(
                connection, completed.credentials(), Cause.credentialReplaced(connection.getId(), actorAccountId));
    }

    /**
     * Refuses the instance that the callback names, before its code gives access at the provider. The name is
     * unverified, so this checks only what the person's own workspace stores.
     *
     * @param connection the connection that the person reconnects, or null for a first connection
     */
    @Transactional(readOnly = true)
    public void validateKnownCallbackTarget(
            ConnectAttempt attempt, @Nullable Connection connection, Map<String, String> params) {
        strategy(attempt.kind())
                .claimedInstance(params)
                .filter(claimed -> !claimed.isBlank())
                .ifPresent(claimed -> {
                    if (connection != null) validateLocalTarget(connection, claimed);
                    else connectionLifecycle.requireNothingToErase(attempt.workspaceId(), attempt.kind(), claimed);
                });
    }

    private void validateTarget(RedirectConnectionStrategy strategy, Connection connection, String providerAccountId) {
        validateLocalTarget(connection, providerAccountId);
        if (providerAccountId.isBlank()) return;
        Optional<String> conflict =
                connectedElsewhere.refusal(strategy, connection.getWorkspaceId(), providerAccountId);
        if (conflict.isPresent()) throw new InstanceConnectedElsewhereException(conflict.get(), null);
    }

    private void validateLocalTarget(Connection connection, String providerAccountId) {
        if (providerAccountId.isBlank()) return;
        long workspaceId = connection.getWorkspaceId();
        var existing = connectionRepository.findByProviderAccount(workspaceId, connection.getKind(), providerAccountId);
        if (existing.isPresent() && !Objects.equals(existing.get().getId(), connection.getId())) {
            throw new IllegalStateException(
                    "This authorization does not belong to that connection. Start the connection again.");
        }
        connectionLifecycle.requireNothingToErase(workspaceId, connection.getKind(), providerAccountId);
        if (connection.getProviderAccountId() != null
                && !providerAccountId.equals(connection.getProviderAccountId())
                && connection.getState() != ConnectionState.DISCONNECTED) {
            throw new IllegalStateException(
                    "Disconnect the current connection before connecting a different provider instance.");
        }
    }

    private Connection resolveCompletionTarget(
            RedirectConnectionStrategy strategy, Connection connection, ConnectFinalization.Completed completed) {
        String providerAccountId = completed.providerAccountId();
        validateTarget(strategy, connection, providerAccountId);
        if (providerAccountId.isBlank()
                || connection.getProviderAccountId() == null
                || providerAccountId.equals(connection.getProviderAccountId())) return connection;
        return create(
                connection.getWorkspaceId(),
                connection.getKind(),
                completed.config() == null ? connection.getConfig() : completed.config());
    }

    private Connection create(long workspaceId, IntegrationKind kind, ConnectionConfig config) {
        var fresh = new Connection(workspaceId, kind, config);
        connectionLifecycle.bindApp(fresh);
        return connectionRepository.save(fresh);
    }

    private static void applyVendorMetadata(
            RedirectConnectionStrategy strategy, Connection connection, ConnectFinalization.Completed completed) {
        if (completed.displayName() != null) {
            connection.setDisplayName(completed.displayName());
        }
        // A null config keeps the config of the row. A row without stored data starts over, because the erasure took
        // what its settings governed.
        if (completed.config() != null) {
            connection.setConfig(
                    connection.getState() == ConnectionState.ACTIVE || connection.getEraseAfter() != null
                            ? strategy.reauthorized(connection.getConfig(), completed.config())
                            : completed.config());
        }
    }

    /** An instance that another workspace holds; the message is safe to show the caller. */
    public static final class InstanceConnectedElsewhereException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public InstanceConnectedElsewhereException(String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }
}
