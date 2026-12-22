package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.EnumMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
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
 * <p>This is intentionally a separate type from {@link ConnectionService}: that one
 * owns the state-machine + audit invariants (called from many places — credential
 * providers, lifecycle webhooks, purge contributor). This service owns admin-only
 * orchestration (list, lookup, inline-credentials Connection
 * creation) and is only called from the REST surface.
 */
@ConditionalOnServerRole
@Service
public class ConnectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(ConnectionAdminService.class);

    /** Decides which connect wins, also for two at once, so nothing checks for another connection before the write. */
    private static final String ONE_OUTLINE_INDEX = "uq_connection_one_outline_per_workspace";

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConnectionRepository connectionRepository;
    private final ConnectionService connectionService;
    private final ProviderResourceRepairs repairs;
    private final ProviderResourceRegistrations registrations;
    private final WorkspaceSummaryQuery workspaces;
    private final ProviderNames.Registered providerNames;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher events;
    private final SourceProviderNamespaces sourceNamespaces;

    public ConnectionAdminService(
            ConnectionRepository connectionRepository,
            ConnectionService connectionService,
            WorkspaceSummaryQuery workspaces,
            ProviderNames.Registered providerNames,
            CredentialBundleConverter credentialConverter,
            ProviderResourceRepairs repairs,
            ProviderResourceRegistrations registrations,
            ApplicationEventPublisher events,
            SourceProviderNamespaces sourceNamespaces) {
        this.events = events;
        this.sourceNamespaces = sourceNamespaces;
        this.repairs = repairs;
        this.registrations = registrations;
        this.connectionRepository = connectionRepository;
        this.connectionService = connectionService;
        this.workspaces = workspaces;
        this.providerNames = providerNames;
        this.credentialConverter = credentialConverter;
    }

    @Transactional(readOnly = true)
    public List<IntegrationCatalogEntryDTO> catalog(long workspaceId, Set<IntegrationKind> connectable) {
        var selected = new EnumMap<IntegrationKind, SummaryRow>(IntegrationKind.class);
        for (var row : connectionRepository.findSummaryRows(workspaceId)) {
            selected.merge(row.kind(), row, ConnectionAdminService::preferred);
        }
        // Only a live SCM binding rules out setting up another SCM.
        var scm = selected.values().stream()
                .filter(row ->
                        row.kind().family() == IntegrationFamily.SCM && row.state() != IntegrationState.UNINSTALLED)
                .map(SummaryRow::kind)
                .findFirst()
                .orElse(null);
        return providerNames.registeredKinds().stream()
                .filter(kind -> !kind.readerOnly())
                .filter(kind -> scm == null || kind.family() != IntegrationFamily.SCM || kind == scm)
                .sorted()
                .map(kind -> catalogEntry(kind, connectable.contains(kind), selected.get(kind)))
                .toList();
    }

    private static SummaryRow preferred(SummaryRow current, SummaryRow candidate) {
        boolean currentLive = current.state() != IntegrationState.UNINSTALLED;
        boolean candidateLive = candidate.state() != IntegrationState.UNINSTALLED;
        if (currentLive != candidateLive) return currentLive ? current : candidate;
        return candidate.createdAt().isAfter(current.createdAt()) ? candidate : current;
    }

    private IntegrationCatalogEntryDTO catalogEntry(
            IntegrationKind kind, boolean connectable, @Nullable SummaryRow row) {
        boolean app = row != null && row.appInstallation();
        return new IntegrationCatalogEntryDTO(
                kind,
                providerNames.displayName(kind),
                row != null && row.state() != IntegrationState.UNINSTALLED,
                connectable,
                row == null ? null : row.id(),
                row == null ? null : row.state(),
                app,
                row != null && !app && row.credentialPresent(),
                row == null || app ? null : row.rotationFailedAt(),
                row == null ? null : row.attentionProblem(),
                row == null ? null : EntityTagPrecondition.format(Long.toString(row.lifecycleGeneration())));
    }

    @Transactional(readOnly = true)
    public List<ConnectionSummaryDTO> listForWorkspace(long workspaceId) {
        return connectionRepository.findSummaryRows(workspaceId).stream()
                .map(ConnectionSummaryDTO::from)
                .toList();
    }

    /**
     * Resolve a Connection by id AND verify it belongs to the path workspaceId.
     * Throws {@link NoSuchElementException} on either branch — we intentionally do NOT
     * distinguish "no such id" from "id exists in another workspace" because the latter
     * would leak workspace boundaries to a probing attacker.
     */
    @Transactional(readOnly = true)
    public Connection findInWorkspaceOrThrow(long workspaceId, long id) {
        Connection connection = connectionRepository
                .findById(id)
                .orElseThrow(() -> new NoSuchElementException("Connection not found: id=" + id));
        Long actualWorkspaceId = connection.getWorkspace() == null
                ? null
                : connection.getWorkspace().getId();
        if (!Objects.equals(actualWorkspaceId, workspaceId)) {
            log.info(
                    "Cross-workspace read attempt: connection={} actualWorkspace={} requestedWorkspace={}",
                    id,
                    actualWorkspaceId,
                    workspaceId);
            throw new NoSuchElementException("Connection not found in workspace " + workspaceId + ": id=" + id);
        }
        return connection;
    }

    /**
     * Persist a Connection from an inline-credential flow and transition it ACTIVE.
     * Credentials are AES-GCM encrypted via {@link CredentialBundleConverter} before the
     * row reaches an ACTIVE state — the {@code credentials_encrypted} / {@code credentials_alg}
     * pair stays in lockstep through {@link Connection#setCredentials}.
     */
    @Transactional
    public InlineConnection createInlineConnection(
            long workspaceId, IntegrationKind kind, ConnectInitiation.Inline inline, @Nullable Long actorAccountId) {
        try {
            InlineConnection connected = connectInline(workspaceId, kind, inline, actorAccountId);
            // A reconnected row changes only at a flush, and the index has to answer inside this method.
            connectionRepository.flush();
            return connected;
        } catch (DataIntegrityViolationException violation) {
            if (!DataIntegrityViolationConstraints.hasName(violation, ONE_OUTLINE_INDEX)) throw violation;
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This workspace already has an Outline connection. Disconnect it before you connect another one.",
                    violation);
        }
    }

    private InlineConnection connectInline(
            long workspaceId, IntegrationKind kind, ConnectInitiation.Inline inline, @Nullable Long actorAccountId) {
        // The activation below waits for the copy fence, which comes before the workspace and connection rows.
        sourceNamespaces.holdBeforeConnection();
        boolean reconnectSource = inline instanceof ConnectInitiation.ReconnectSource;
        // Hold the workspace status steady while reconnecting.
        var workspace = (reconnectSource
                        ? workspaces.findStateForUpdate(workspaceId)
                        : workspaces.findState(workspaceId))
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));

        if (kind.readerOnly() || (kind.family() == IntegrationFamily.SCM) != reconnectSource) {
            throw new IllegalStateException(kind + " cannot use this inline connection flow");
        }
        String instanceKey = inline.instanceKey();
        CredentialBundle credentials = inline.credentials();
        ConnectionConfig config = switch (inline) {
            case ConnectInitiation.Install install -> install.config();
            case ConnectInitiation.ReconnectSource reconnect ->
                reconnectSource(workspaceId, workspace.active(), kind, reconnect);
        };
        repairs.requireAdoptable(new IntegrationRef(kind, workspaceId, instanceKey), config, credentials);
        // Reconnect-friendly upsert: (workspace, kind, instance_key) is unique, so a previous
        // UNINSTALLED install of the same vendor instance is revived with fresh config +
        // credentials instead of colliding — the guarded INITIATE reconnect in
        // ConnectionService.transition allows the UNINSTALLED → ACTIVE revival.
        var previous = connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, instanceKey);
        Connection connection = previous.map(existing -> {
                    Connection locked = registrations.prepareCredentialCompletion(existing, config, credentials);
                    locked.setConfig(config);
                    return locked;
                })
                .orElseGet(() -> connectionRepository.save(new Connection(
                        Objects.requireNonNull(entityManager).getReference(Workspace.class, workspace.id()),
                        kind,
                        instanceKey,
                        config)));

        persistCredentials(connection, credentials);

        String correlationId = "initiate-" + connection.getId() + "-" + UUID.randomUUID();
        connection = connectionService.transition(
                connection,
                TransitionRequest.byAccount(
                        IntegrationState.ACTIVE,
                        "INITIATE",
                        "ADMIN",
                        actorAccountId,
                        correlationId,
                        "Inline credentials accepted"));
        log.info("Initiated inline Connection id={} workspace={} kind={}", connection.getId(), workspaceId, kind);
        return new InlineConnection(connection, previous.isEmpty());
    }

    /** An active connection, and whether this request made its row or revived an earlier one. */
    public record InlineConnection(Connection connection, boolean created) {}

    private void persistCredentials(Connection connection, CredentialBundle bundle) {
        connection.setCredentials(bundle, credentialConverter);
        events.publishEvent(new ConnectionCredentialsReplacedEvent(
                connection.getId(), connection.getWorkspace().getId(), connection.getKind()));
        log.debug(
                "Encrypted credentials for connection={} kind={} (bundle type={})",
                connection.getId(),
                connection.getKind(),
                bundle.getClass().getSimpleName());
    }

    private ConnectionConfig reconnectSource(
            long workspaceId, boolean active, IntegrationKind kind, ConnectInitiation.ReconnectSource reconnect) {
        String provider = providerNames.displayName(kind);
        if (!active) {
            throw new InvalidInputException("Resume this workspace before reconnecting " + provider + ".");
        }
        if (connectionRepository.findByWorkspaceId(workspaceId).stream()
                .anyMatch(connection -> connection.getKind().family() == kind.family()
                        && connection.getState() != IntegrationState.UNINSTALLED)) {
            throw new InvalidInputException(
                    "Disconnect the current source-control integration before reconnecting " + provider + ".");
        }

        Connection previous = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, reconnect.instanceKey())
                .orElseThrow(() ->
                        new InvalidInputException("This workspace has no " + provider + " connection to reconnect."));
        long previousId = previous.getId();
        ConnectionConfig planned = previous.getConfig().updatedBy(reconnect.reconfigure());
        Long expectedVersion = previous.getVersion();
        repairs.requireAdoptableChange(previous, planned, reconnect.credentials());
        connectionRepository.acquireLifecycleLock(previousId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(previous);
        if (!Objects.equals(expectedVersion, previous.getVersion())) {
            throw new TransientDataAccessResourceException(
                    "The " + provider + " connection changed before reconnecting");
        }
        if (previous.getState() != IntegrationState.UNINSTALLED) {
            throw new InvalidInputException("This " + provider + " connection changed. Reload before reconnecting.");
        }
        return previous.getConfig().updatedBy(reconnect.reconfigure());
    }
}
