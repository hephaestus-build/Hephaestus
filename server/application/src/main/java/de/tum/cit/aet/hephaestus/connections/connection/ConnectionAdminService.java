package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAdmins;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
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
 * rule and the {@code CodeQualityTest.controllersAreThin} 5-param ceiling.
 *
 * <p>This is intentionally a separate type from {@link ConnectionLifecycle}: that one
 * owns the state-machine + audit invariants (called from many places — lifecycle
 * webhooks, purge contributor). This service owns admin-only
 * orchestration (list, lookup, inline-credentials Connection
 * creation) and is only called from the REST surface.
 */
@ConditionalOnServerRole
@Service
public class ConnectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(ConnectionAdminService.class);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Which connection of a tool the catalog shows: the active one, then one whose data waits for its erasure, then the
     * newest. A reconnect keeps the row, so the age of a row does not say which one ended last.
     */
    private static final Comparator<SummaryRow> SHOWN_FIRST = Comparator.comparing(
                    (SummaryRow row) -> row.state() == ConnectionState.ACTIVE)
            .thenComparing(row -> row.eraseAfter() != null)
            .thenComparing(SummaryRow::createdAt);

    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderResourceOperations operations;
    private final ProviderResourceRegistrations registrations;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceAdmins admins;
    private final IntegrationCatalog.Registered providerNames;
    private final StoreCredential storedCredentials;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ConnectableKinds connectable;
    private final ConnectionErasures erasures;
    private final ConnectionDataSweeper dataSweeper;

    public ConnectionAdminService(
            ConnectionRepository connectionRepository,
            ConnectionLifecycle connectionLifecycle,
            WorkspaceSummaryQuery workspaces,
            WorkspaceAdmins admins,
            IntegrationCatalog.Registered providerNames,
            StoreCredential storedCredentials,
            ProviderResourceOperations operations,
            ProviderResourceRegistrations registrations,
            SourceProviderNamespaces sourceNamespaces,
            ConnectableKinds connectable,
            ConnectionErasures erasures,
            ConnectionDataSweeper dataSweeper) {
        this.connectable = connectable;
        this.erasures = erasures;
        this.dataSweeper = dataSweeper;
        this.sourceNamespaces = sourceNamespaces;
        this.operations = operations;
        this.registrations = registrations;
        this.connectionRepository = connectionRepository;
        this.connectionLifecycle = connectionLifecycle;
        this.workspaces = workspaces;
        this.admins = admins;
        this.providerNames = providerNames;
        this.storedCredentials = storedCredentials;
    }

    @Transactional(readOnly = true)
    public List<IntegrationCatalogEntryDTO> catalog(long workspaceId) {
        var selected = new EnumMap<IntegrationKind, SummaryRow>(IntegrationKind.class);
        var rows = connectionRepository.findSummaryRows(workspaceId);
        for (var row : rows) {
            selected.merge(row.kind(), row, BinaryOperator.maxBy(SHOWN_FIRST));
        }
        // Only a live SCM binding rules out setting up another SCM.
        var scm = selected.values().stream()
                .filter(row ->
                        row.kind().family() == IntegrationFamily.SCM && row.state() != ConnectionState.DISCONNECTED)
                .map(SummaryRow::kind)
                .findFirst()
                .orElse(null);
        return providerNames.connectableKinds().stream()
                .filter(kind -> scm == null || kind.family() != IntegrationFamily.SCM || kind == scm)
                .sorted()
                .map(kind -> catalogEntry(kind, selected.get(kind), isErasing(kind.family(), rows)))
                .toList();
    }

    /**
     * Whether an ended connection of the family still waits for an erasure that is due. The owners erase by family, so
     * until then no tool of the family can be connected.
     */
    private boolean isErasing(IntegrationFamily family, List<SummaryRow> rows) {
        var ofFamily =
                rows.stream().filter(row -> row.kind().family() == family).toList();
        return ofFamily.stream().noneMatch(row -> row.state() == ConnectionState.ACTIVE)
                && ofFamily.stream().anyMatch(row -> erasures.isDue(row.eraseAfter()));
    }

    private IntegrationCatalogEntryDTO catalogEntry(IntegrationKind kind, @Nullable SummaryRow row, boolean erasing) {
        boolean app = row != null && row.appInstallation();
        var noAction = erasing ? IntegrationNoActionReason.ERASING : noActionReason(kind, row);
        return new IntegrationCatalogEntryDTO(
                kind,
                providerNames.displayName(kind),
                noAction == null ? nextAction(kind, row) : IntegrationNextAction.NONE,
                noAction,
                row == null ? null : row.id(),
                row == null ? null : row.state(),
                app,
                row != null && !app && row.credentialPresent(),
                row == null ? null : ConnectionProblemDTO.from(row.problem()),
                row == null ? null : disconnectEffects(row),
                row == null ? null : row.eraseAfter(),
                row == null ? null : EntityTagPrecondition.format(Long.toString(row.lifecycleGeneration())));
    }

    /** Also for a connection that its provider ended: an admin can erase its data before the date. */
    private @Nullable DisconnectEffectsDTO disconnectEffects(SummaryRow row) {
        boolean ended = row.state() == ConnectionState.DISCONNECTED;
        if (ended && row.eraseAfter() == null) return null;
        return erasures.effects(row.kind(), ended, row.appInstallation())
                .map(DisconnectEffectsDTO::from)
                .orElse(null);
    }

    private @Nullable IntegrationNoActionReason noActionReason(IntegrationKind kind, @Nullable SummaryRow row) {
        boolean offered = connectable.all().contains(kind);
        if (row != null && row.state() == ConnectionState.ACTIVE) {
            // Source control still syncs its connection when an admin cannot connect it here any more.
            if (!offered && kind.family() != IntegrationFamily.SCM) return IntegrationNoActionReason.NOT_ENABLED;
            boolean stopped =
                    row.problems().stream().anyMatch(problem -> problem.type().stopsSync());
            return stopped ? IntegrationNoActionReason.PROBLEM : null;
        }
        if (!offered) return IntegrationNoActionReason.NOT_ENABLED;
        boolean reconnects = row != null && connectable.reconnects(kind);
        return kind.family() == IntegrationFamily.SCM && !reconnects
                ? IntegrationNoActionReason.CHOSEN_WITH_WORKSPACE
                : null;
    }

    private static IntegrationNextAction nextAction(IntegrationKind kind, @Nullable SummaryRow row) {
        if (row != null && row.state() == ConnectionState.ACTIVE) return IntegrationNextAction.SYNC;
        return kind.family() == IntegrationFamily.SCM ? IntegrationNextAction.RECONNECT : IntegrationNextAction.CONNECT;
    }

    @Transactional(readOnly = true)
    public List<ConnectionSummaryDTO> listForWorkspace(long workspaceId) {
        return connectionRepository.findSummaryRows(workspaceId).stream()
                .map(ConnectionSummaryDTO::from)
                .toList();
    }

    /**
     * The connection of this workspace. A connection of another workspace is as unknown as one that does not exist, and
     * the query never loads it.
     */
    @Transactional(readOnly = true)
    public Connection findInWorkspaceOrThrow(long workspaceId, long id) {
        return connectionRepository
                .findByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() ->
                        new NoSuchElementException("Connection not found in workspace " + workspaceId + ": id=" + id));
    }

    /**
     * Persist a Connection from an inline-credential flow and transition it ACTIVE.
     * Credentials are AES-GCM encrypted via {@link CredentialBundleConverter} before the
     * row reaches an ACTIVE state — the {@code credentials_encrypted} / {@code credentials_alg}
     * pair stays in lockstep through {@link Connection#setCredentials}.
     */
    @Transactional
    public InlineConnection createInlineConnection(
            long workspaceId, IntegrationKind kind, ConnectInitiation.Inline inline, long actorAccountId) {
        try {
            InlineConnection connected = connectInline(workspaceId, kind, inline, actorAccountId);
            // A reconnected row changes only at a flush, and the index has to answer inside this method.
            connectionRepository.flush();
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

    private ResponseStatusException alreadyConnected(IntegrationKind kind, @Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This workspace already has a connection to " + providerNames.displayName(kind)
                        + ". Disconnect it before you connect another one.",
                cause);
    }

    private InlineConnection connectInline(
            long workspaceId, IntegrationKind kind, ConnectInitiation.Inline inline, long actorAccountId) {
        // The activation below waits for the copy fence, which comes before the workspace and connection rows.
        sourceNamespaces.holdBeforeConnection();
        boolean reconnectSource = inline instanceof ConnectInitiation.ReconnectSource;
        // Two connects of one workspace wait for each other, and for the erasure of a connection that ended. This also
        // holds the workspace status steady.
        var workspace = workspaces
                .findStateForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        // The role was checked when the request came, and it can have changed while the provider answered.
        admins.require(workspaceId, actorAccountId);

        if (!providerNames.connectableKinds().contains(kind)
                || (kind.family() == IntegrationFamily.SCM) != reconnectSource) {
            throw new IllegalStateException(kind + " cannot use this inline connection flow");
        }
        CredentialBundle credentials = inline.credentials();
        ConnectionConfig config = switch (inline) {
            case ConnectInitiation.Install install -> install.config();
            case ConnectInitiation.ReconnectSource reconnect ->
                reconnectSource(workspaceId, workspace.active(), kind, reconnect);
        };
        operations.requireAdoptable(new ConnectionTarget(kind, workspaceId, null), config, credentials);
        // A workspace has one row for each account, so a disconnected one is connected again with the fresh config and
        // credentials. The check that made `inline` allows the lifecycle to do so.
        var previous = switch (inline) {
            case ConnectInitiation.Install install ->
                connectionRepository.findByProviderAccount(
                        workspaceId, kind, Objects.requireNonNull(config.providerAccountId()));
            case ConnectInitiation.ReconnectSource reconnect ->
                connectionRepository.findByIdAndWorkspaceId(reconnect.connectionId(), workspaceId);
        };
        Connection connection = previous.map(existing -> {
                    Connection locked = registrations.prepareCredentialCompletion(existing, config, credentials);
                    // The same account at another address is the same row, so no index can refuse it.
                    if (!locked.admitsServerOf(config)) throw alreadyConnected(kind, null);
                    if (operations.firstAttemptPendingElsewhere(locked, config)) {
                        // Time does not end this wait: no removal is sent until an instance admin acts.
                        registrations.requireProviderChanges();
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Hephaestus is still removing its webhook from the previous "
                                        + providerNames.displayName(kind)
                                        + " address. This can take up to an hour. Then connect again.");
                    }
                    locked.setConfig(config);
                    return locked;
                })
                .orElseGet(() -> connectionRepository.save(new Connection(workspaceId, kind, config)));

        storedCredentials.store(connection, credentials, Cause.credentialReplaced(connection.getId(), actorAccountId));

        connection = connectionLifecycle.connect(connection, inline, actorAccountId);
        if (inline instanceof ConnectInitiation.ReconnectSource source) {
            connectable.reconnected(kind, workspaceId, source);
        }
        log.info("Initiated inline Connection id={} workspace={} kind={}", connection.getId(), workspaceId, kind);
        return new InlineConnection(connection, previous.isEmpty());
    }

    /**
     * Ends the connection as {@link ConnectionLifecycle#disconnect} does, then erases its data at once. The two steps are
     * two transactions: a failed erasure never brings the connection back.
     *
     * @param accountId the admin who asks. The role counts as it is once the workspace and the connection are locked
     */
    public void disconnect(
            Connection connection,
            long accountId,
            Cause cause,
            @Nullable ConnectionStrategy strategy,
            Consumer<Connection> admit) {
        connectionLifecycle.disconnect(connection, cause, strategy, locked -> {
            admins.require(locked.getWorkspaceId(), accountId);
            admit.accept(locked);
        });
        dataSweeper.eraseNow(connection.getWorkspaceId(), connection.getId());
    }

    /** An active connection, and whether this request made its row or revived an earlier one. */
    public record InlineConnection(Connection connection, boolean created) {}

    private ConnectionConfig reconnectSource(
            long workspaceId, boolean active, IntegrationKind kind, ConnectInitiation.ReconnectSource reconnect) {
        String provider = providerNames.displayName(kind);
        if (!active) {
            throw new InvalidInputException("Resume this workspace before reconnecting " + provider + ".");
        }
        if (connectionRepository.findByWorkspaceId(workspaceId).stream()
                .anyMatch(connection -> connection.getKind().family() == kind.family()
                        && connection.getState() != ConnectionState.DISCONNECTED)) {
            throw new InvalidInputException(
                    "Disconnect the current source-control integration before reconnecting " + provider + ".");
        }

        Connection previous = connectionRepository
                .findByIdAndWorkspaceId(reconnect.connectionId(), workspaceId)
                .filter(connection -> connection.getKind() == kind)
                .orElseThrow(() ->
                        new InvalidInputException("This workspace has no " + provider + " connection to reconnect."));
        long previousId = previous.getId();
        ConnectionConfig planned = previous.getConfig().reconnected();
        Long expectedVersion = previous.getVersion();
        operations.requireAdoptableChange(previous, planned, reconnect.credentials());
        connectionRepository.acquireLifecycleLock(previousId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(previous);
        if (!Objects.equals(expectedVersion, previous.getVersion())) {
            throw new TransientDataAccessResourceException(
                    "The " + provider + " connection changed before reconnecting");
        }
        if (previous.getState() != ConnectionState.DISCONNECTED) {
            throw new InvalidInputException("This " + provider + " connection changed. Reload before reconnecting.");
        }
        return previous.getConfig().reconnected();
    }
}
