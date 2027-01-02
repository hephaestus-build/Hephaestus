package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.persistence.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Application-layer facade for the Connection registry's admin operations. Owns all
 * direct repository access so the {@link ConnectionController} stays a thin HTTP
 * adapter — required by the {@code ArchitectureTest.controllersDoNotAccessRepositories}
 * rule.
 *
 * <p>This is intentionally a separate type from {@link ConnectionLifecycle}: that one
 * owns the state-machine + audit invariants (called from many places — lifecycle
 * webhooks, purge contributor). This service owns admin-only
 * orchestration (lookup, inline-credentials Connection creation, disconnect)
 * and is only called from the REST surface. {@link ConnectionCatalog} owns what the admin pages read.
 */
@ConditionalOnServerRole
@Service
public class ConnectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(ConnectionAdminService.class);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderResourceAdoption adoption;
    private final ProviderResourceRegistrations registrations;
    private final WorkspaceSummaryQuery workspaces;
    private final MemberLocks memberLocks;
    private final IntegrationCatalog tools;
    private final StoreCredential storedCredentials;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ConnectedRepositories repositories;
    private final ConnectionDataSweeper dataSweeper;
    private final EndingTokens endingTokens;

    public ConnectionAdminService(
            ConnectionRepository connectionRepository,
            ConnectionLifecycle connectionLifecycle,
            WorkspaceSummaryQuery workspaces,
            MemberLocks memberLocks,
            IntegrationCatalog tools,
            StoreCredential storedCredentials,
            ProviderResourceAdoption adoption,
            ProviderResourceRegistrations registrations,
            SourceProviderNamespaces sourceNamespaces,
            ConnectedRepositories repositories,
            ConnectionDataSweeper dataSweeper,
            EndingTokens endingTokens) {
        this.endingTokens = endingTokens;
        this.repositories = repositories;
        this.dataSweeper = dataSweeper;
        this.sourceNamespaces = sourceNamespaces;
        this.adoption = adoption;
        this.registrations = registrations;
        this.connectionRepository = connectionRepository;
        this.connectionLifecycle = connectionLifecycle;
        this.workspaces = workspaces;
        this.memberLocks = memberLocks;
        this.tools = tools;
        this.storedCredentials = storedCredentials;
    }

    /**
     * The connection of this workspace. A connection of another workspace is as unknown as one that does not exist, and
     * the query never loads it.
     */
    @Transactional(readOnly = true)
    public Connection findInWorkspaceOrThrow(long workspaceId, long id) {
        return requireConnection(workspaceId, id);
    }

    private Connection requireConnection(long workspaceId, long id) {
        return connectionRepository
                .findByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
    }

    /**
     * Persist a Connection from an inline-credential flow and transition it ACTIVE.
     * Credentials are AES-GCM encrypted via {@link CredentialBundleConverter} before the
     * row reaches an ACTIVE state — the {@code credentials_encrypted} / {@code credentials_alg}
     * pair stays in lockstep through {@link Connection#setCredentials}.
     */
    @Transactional
    public InlineConnection createInlineConnection(
            long workspaceId, IntegrationKind kind, CheckedConnect inline, long actorAccountId) {
        try {
            InlineConnection connected = connectInline(workspaceId, kind, inline, actorAccountId);
            // A reconnected row changes only at a flush, and the index has to answer inside this method.
            connectionRepository.flush();
            refuseTwin(workspaceId, kind, connected.connection());
            return connected;
        } catch (DataIntegrityViolationException violation) {
            // The disconnected row got its token first, so its activation meets a token that another one took
            // meanwhile.
            if (TokenInUseException.caused(violation)) throw new TokenInUseException(violation);
            // The indexes decide which connect wins, also for two at once, so nothing checks for another
            // connection before the write.
            if (!DataIntegrityViolationConstraints.isDuplicateIn(violation, "connection")) throw violation;
            throw alreadyConnected(kind, violation);
        }
    }

    @Transactional
    public InlineConnection addSource(
            long workspaceId, IntegrationKind kind, WorkspaceTokens.Confirmed confirmed, long actorAccountId) {
        sourceNamespaces.holdBeforeConnection();
        var workspace = workspaces
                .findStateForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        requireAdmin(memberLocks.holdAdmin(workspaceId, actorAccountId));
        if (!workspace.active()) throw new InvalidInputException("Resume this workspace before connecting a source.");
        var choice = Objects.requireNonNull(confirmed.selection());
        try {
            long id = confirmed.attach(workspaceId);
            repositories.followFirst(workspaceId, id, choice.mode(), choice.repositories());
            connectionRepository.flush();
            Connection connected = requireConnection(workspaceId, id);
            refuseTwin(workspaceId, kind, connected);
            return new InlineConnection(connected, true);
        } catch (DataIntegrityViolationException violation) {
            if (TokenInUseException.caused(violation)) throw new TokenInUseException(violation);
            if (!DataIntegrityViolationConstraints.isDuplicateIn(violation, "connection")) throw violation;
            throw alreadyConnected(kind, violation);
        }
    }

    private void refuseSecondConnection(long workspaceId, IntegrationKind kind, ConnectionConfig config) {
        if (!tools.severalConnections(kind)
                && connectionRepository.findViewsByWorkspaceId(workspaceId).stream()
                        .anyMatch(other -> other.active()
                                && other.kind().equals(kind)
                                && !Objects.equals(other.providerAccountId(), config.providerAccountId())))
            throw alreadyConnected(kind, null);
    }

    /** An index refuses the same token twice, but not a second token of the same group. The caller holds the workspace. */
    private void refuseTwin(long workspaceId, IntegrationKind kind, Connection connected) {
        if (connectionRepository.hasActiveTwin(workspaceId, Objects.requireNonNull(connected.getId())))
            throw alreadyConnected(kind, null);
    }

    public static void requireAdmin(boolean held) {
        if (!held)
            throw new AccessForbiddenException(
                    "You can no longer manage this workspace, so Hephaestus changed nothing.");
    }

    private ResponseStatusException alreadyConnected(IntegrationKind kind, @Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                kind.family() == IntegrationFamily.SCM
                        ? "This workspace already has a connection to this " + kind.displayName() + " account."
                        : "This workspace already has a connection to " + kind.displayName()
                                + ". Disconnect it before you connect another one.",
                cause);
    }

    private static ResponseStatusException connectedAtAnotherAddress(Connection connected) {
        String tool = connected.getKind().displayName();
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This " + tool + " workspace is already connected at "
                        + connected.getConfig().configuredUrl()
                        + ". A second connection would show its work twice. If " + tool
                        + " moved to the new address, disconnect that connection first, then connect again.");
    }

    private InlineConnection connectInline(
            long workspaceId, IntegrationKind kind, CheckedConnect inline, long actorAccountId) {
        // The activation below waits for the copy fence, which comes before the workspace and connection rows.
        sourceNamespaces.holdBeforeConnection();
        boolean reconnectSource = inline instanceof CheckedConnect.ReconnectSource;
        // Two connects of one workspace wait for each other, and for the erasure of a connection that ended. This also
        // holds the workspace status steady.
        var workspace = workspaces
                .findStateForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        // The role was checked when the request came, and it can have changed while the provider answered.
        requireAdmin(memberLocks.holdAdmin(workspaceId, actorAccountId));

        if (!tools.connectableKinds().contains(kind) || (kind.family() == IntegrationFamily.SCM) != reconnectSource) {
            throw new IllegalStateException(kind + " cannot use this inline connection flow");
        }
        CredentialBundle credentials = inline.credentials();
        ConnectionConfig config = switch (inline) {
            case CheckedConnect.Install install -> install.config();
            case CheckedConnect.ReconnectSource reconnect ->
                reconnectSource(workspaceId, workspace.active(), kind, reconnect);
        };
        adoption.requireAdoptable(new ConnectionTarget(kind, workspaceId, null), config, credentials);
        refuseSecondConnection(workspaceId, kind, config);
        // A workspace has one row for each account, so a disconnected one is connected again with the fresh config and
        // credentials. The check that made `inline` allows the lifecycle to do so.
        var previous = switch (inline) {
            case CheckedConnect.Install install ->
                connectionRepository.findByProviderAccount(
                        workspaceId, kind, Objects.requireNonNull(config.providerAccountId()));
            case CheckedConnect.ReconnectSource reconnect ->
                connectionRepository.findByIdAndWorkspaceId(reconnect.connectionId(), workspaceId);
        };
        Connection connection = previous.map(existing -> {
                    Connection locked = registrations.prepareCredentialCompletion(existing, config, credentials);
                    // The same account at another address is the same row, so no index can refuse it.
                    if (!locked.admitsServerOf(config)) throw connectedAtAnotherAddress(locked);
                    if (adoption.firstAttemptPendingElsewhere(locked, config)) {
                        // Time does not end this wait: no removal is sent until an instance admin acts.
                        registrations.requireProviderChanges();
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Hephaestus is still removing its webhook from the previous "
                                        + kind.displayName()
                                        + " address. This can take up to an hour. Then connect again.");
                    }
                    locked.setConfig(config);
                    connectionLifecycle.bindApp(locked);
                    return locked;
                })
                .orElseGet(() -> {
                    var fresh = new Connection(workspaceId, kind, config);
                    connectionLifecycle.bindApp(fresh);
                    return connectionRepository.save(fresh);
                });

        storedCredentials.store(connection, credentials, Cause.credentialReplaced(connection.getId(), actorAccountId));

        connection = connectionLifecycle.connect(connection, inline, actorAccountId);
        if (inline instanceof CheckedConnect.ReconnectSource source) {
            var account = source.account();
            long nativeId =
                    Long.parseLong(Objects.requireNonNull(source.confirmed().tokenAccountId()));
            connection.confirmRoot(new Connection.Root(nativeId, account.type(), account.name(), null));
            connection.setDisplayName(account.name());
        }
        log.info("Initiated inline Connection id={} workspace={} kind={}", connection.getId(), workspaceId, kind);
        return new InlineConnection(connection, previous.isEmpty());
    }

    /**
     * Ends the connection as {@link ConnectionLifecycle#disconnect} does, then tries to erase its data. Each owner commits
     * separately, so a failed erasure never brings the connection back.
     *
     * @param accountId the admin who asks. The role counts as it is once the workspace and the connection are locked
     * @param precondition names the connection and what its disconnect does, as the admin read them
     */
    public void disconnect(
            Connection connection,
            long accountId,
            Cause cause,
            @Nullable ConnectionStrategy strategy,
            @Nullable EntityTagPrecondition precondition) {
        connectionLifecycle.disconnect(connection, cause, strategy, locked -> {
            requireAdmin(memberLocks.holdAdmin(locked.getWorkspaceId(), accountId));
            boolean tokenEnds = endingTokens.endsWith(
                    locked.getWorkspaceId(), locked.getId(), locked.getKind(), locked.getConfig());
            EntityTagPrecondition.requireExact(
                    precondition, EndingTokens.disconnectTag(locked.getLifecycleGeneration(), tokenEnds));
        });
        dataSweeper.eraseNow(connection.getWorkspaceId(), connection.getId());
    }

    /** An active connection, and whether this request made its row or revived an earlier one. */
    public record InlineConnection(Connection connection, boolean created) {}

    private ConnectionConfig reconnectSource(
            long workspaceId, boolean active, IntegrationKind kind, CheckedConnect.ReconnectSource reconnect) {
        String provider = kind.displayName();
        if (!active) {
            throw new InvalidInputException("Resume this workspace before reconnecting " + provider + ".");
        }
        Connection previous = connectionRepository
                .findByIdAndWorkspaceId(reconnect.connectionId(), workspaceId)
                .filter(connection -> connection.getKind().equals(kind))
                .orElseThrow(() ->
                        new InvalidInputException("This workspace has no " + provider + " connection to reconnect."));
        var current = previous.getConfig();
        String accountId = current.tokenAccountId();
        if (!ServerAddress.same(current.configuredUrl(), reconnect.confirmed().configuredUrl())
                || (accountId != null && !accountId.equals(reconnect.confirmed().tokenAccountId()))) {
            throw new InvalidInputException("This " + provider + " connection changed. Reload before reconnecting.");
        }
        long previousId = previous.getId();
        ConnectionConfig planned = previous.getConfig().reconnected(reconnect.confirmed());
        Long expectedVersion = previous.getVersion();
        adoption.requireAdoptableChange(previous, planned, reconnect.credentials());
        connectionRepository.acquireLifecycleLock(previousId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(previous);
        if (!Objects.equals(expectedVersion, previous.getVersion())) {
            throw new TransientDataAccessResourceException(
                    "The " + provider + " connection changed before reconnecting");
        }
        if (previous.getState() != ConnectionState.DISCONNECTED) {
            throw new InvalidInputException("This " + provider + " connection changed. Reload before reconnecting.");
        }
        return previous.getConfig().reconnected(reconnect.confirmed());
    }
}
