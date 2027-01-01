package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.DataHolder;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the adapter of a tool reads of its own connections. The stored settings stay inside Connections.
 *
 * <p>Some questions start from an account at the provider, or from data that outlives the connection: a removed
 * connection keeps its data until the erasure.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StoredConnectionQuery {
    private final ConnectionRepository connections;
    private final ConnectionWebhooks webhooks;

    /** The workspace's connections of this kind in any state, the newest first. */
    public List<StoredConnection> findAll(long workspaceId, IntegrationKind kind) {
        return connections.findStored(workspaceId, kind);
    }

    /** The connection that is active now. */
    public Optional<StoredConnection> findActive(long workspaceId, IntegrationKind kind) {
        return ConnectionRepository.unique(active(workspaceId, kind));
    }

    /** All active connections of this tool, including independent accounts on the same server. */
    public List<StoredConnection> active(long workspaceId, IntegrationKind kind) {
        return connections.findStored(workspaceId, kind, ConnectionState.ACTIVE);
    }

    /** Whether another source can keep the workspace running after an uninstall. */
    public boolean hasActiveSource(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .anyMatch(row -> row.active() && row.kind().family() == IntegrationFamily.SCM);
    }

    /** The connection that the reference names, if it is active. */
    public Optional<StoredConnection> findActive(WorkspaceConnectionRef ref) {
        return connections
                .findStored(ref.workspaceId(), ref.kind(), ref.connectionId())
                .filter(StoredConnection::active);
    }

    /**
     * The active connection that registered this webhook and receives its deliveries on {@code route}. Empty when the
     * webhook is not known, another route received it, or the connection forgot it, as each reconnect does.
     */
    public Optional<StoredConnection> findActive(
            IntegrationKind kind, WebhookSet.Target target, String webhookId, String route) {
        var matches = webhooks.holders(target, webhookId).stream()
                .filter(holder -> route.equals(holder.route()))
                .toList();
        return ConnectionRepository.unique(matches)
                .flatMap(holder ->
                        findActive(new WorkspaceConnectionRef(kind, holder.workspaceId(), null, holder.connectionId())))
                // A reconnect, also at another address, replaces the fencing token as it forgets the webhook. So the
                // webhook is read again after the connection: the new server must not receive work of the old one.
                .filter(connection -> isRegistered(connection, webhookId, route));
    }

    private boolean isRegistered(StoredConnection connection, String webhookId, String route) {
        WebhookSet now = webhooks.find(connection.workspaceId(), connection.id());
        return route.equals(now.route())
                && now.hooks().stream().anyMatch(hook -> hook.nativeId().equals(webhookId));
    }

    /** The sole active connection, or the latest removal awaiting erasure if none is active. */
    public Optional<StoredConnection> findStored(long workspaceId, IntegrationKind kind) {
        var rows = findWithData(workspaceId, kind);
        var active = rows.stream().filter(ConnectionView::active).toList();
        var selected = active.isEmpty() ? rows.stream().findFirst() : ConnectionRepository.unique(active);
        return selected.flatMap(connection -> connections.findStored(workspaceId, kind, connection.id()));
    }

    /**
     * The connections whose data is stored, from one read: active connections, then the removed ones that wait for their
     * erasure, the latest date first.
     */
    public List<ConnectionView> findWithData(long workspaceId, IntegrationKind kind) {
        return connections.findViewsWithData(workspaceId, kind);
    }

    /** Every connection of this kind that the workspace ever had, in any state. */
    public List<ConnectionView> findEver(long workspaceId, IntegrationKind kind) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .filter(connection -> connection.kind().equals(kind))
                .toList();
    }

    /** The workspaces that store data of a connection of this kind. */
    public List<Long> findWorkspaceIdsWithData(IntegrationKind kind) {
        return connections.findWorkspaceIdsWithData(kind);
    }

    /** The connections of every workspace to these servers, in any state, for the export and the erasure of a person. */
    public List<StoredConnection> findAt(IntegrationKind kind, Collection<Long> serverIds) {
        return serverIds.isEmpty() ? List.of() : connections.findStoredAt(kind, serverIds);
    }

    /** The workspace of the only active connection to this account. Two of them name no workspace. */
    public Optional<Long> findActiveWorkspaceId(IntegrationKind kind, String providerAccountId) {
        return only(connections.findWorkspaceIdsByKindAndProviderAccountIdAndState(
                kind, providerAccountId, ConnectionState.ACTIVE, Limit.of(2)));
    }

    /**
     * The workspace whose active connection uses this App installation, else the latest that used it. A removed
     * connection stays as history, so a late report of the provider still finds its workspace.
     */
    public Optional<Long> findInstallationWorkspaceId(long installationId) {
        return connections.findInstallationWorkspaceId(installationId);
    }

    /**
     * The workspace that stores the data of this account: the one with the only active connection, else the only one
     * that keeps the data of a removed connection. One read answers, so a reconnect cannot hide both.
     */
    public Optional<Long> findWorkspaceIdWithData(IntegrationKind kind, String providerAccountId) {
        var holders = connections.findDataHolders(kind, providerAccountId);
        var active = holders.stream()
                .filter(holder -> holder.state() == ConnectionState.ACTIVE)
                .toList();
        return only((active.isEmpty() ? holders : active)
                .stream().map(DataHolder::workspaceId).toList());
    }

    private static Optional<Long> only(List<Long> workspaceIds) {
        return workspaceIds.size() == 1 ? Optional.of(workspaceIds.getFirst()) : Optional.empty();
    }

    /** The workspaces that ever had a connection to one of these accounts, in any state. */
    public List<AccountWorkspace> findWorkspacesOfAccounts(
            IntegrationKind kind, Collection<String> providerAccountIds) {
        return connections.findWorkspacesOfAccounts(kind, providerAccountIds);
    }

    public boolean credentialRefused(WorkspaceConnectionRef ref) {
        return connections
                .findSummaryRow(ref.workspaceId(), ref.connectionId())
                .filter(row -> row.kind().equals(ref.kind()))
                .stream()
                .flatMap(row -> row.problems().stream())
                .anyMatch(problem -> problem.type() == ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    /** Since when the provider refuses the credential. An earlier release did not record the time. */
    public Optional<Instant> findCredentialRefusedSince(long workspaceId, IntegrationKind kind) {
        return connections.findCredentialRefusedSince(workspaceId, kind);
    }

    /** When the latest connection whose data still waits for its erasure was removed. */
    public Optional<Instant> findRemovedAt(long workspaceId, IntegrationKind kind) {
        return Optional.ofNullable(connections.findRemovedAt(workspaceId, kind));
    }

    public List<Long> findActiveWorkspaceIds(IntegrationKind kind) {
        return connections.findWorkspaceIdsByKindAndState(kind, ConnectionState.ACTIVE);
    }

    /**
     * All values come from one row. The credential itself is not among them: {@link StoredCredentials} gives it.
     *
     * @param activatedAt when the connection last became active; null when no record names the time
     */
    public record StoredConnection(
            long workspaceId,
            ConnectionFencingToken fencingToken,
            boolean active,
            ConnectionConfig config,
            boolean hasCredentials,
            @Nullable Instant activatedAt,
            @Nullable Long serverId) {
        static StoredConnection of(Connection connection) {
            return new StoredConnection(
                    connection.getWorkspaceId(),
                    connection.fencingToken(),
                    connection.getState() == ConnectionState.ACTIVE,
                    connection.getConfig(),
                    connection.hasCredentials(),
                    connection.getActivatedAt(),
                    connection.getServerId());
        }

        StoredConnection(
                long workspaceId,
                long id,
                IntegrationKind kind,
                long lifecycleGeneration,
                long credentialGeneration,
                ConnectionState state,
                ConnectionConfig config,
                boolean hasCredentials,
                @Nullable Instant activatedAt,
                @Nullable Long serverId) {
            this(
                    workspaceId,
                    new ConnectionFencingToken(id, kind, lifecycleGeneration, credentialGeneration),
                    state == ConnectionState.ACTIVE,
                    config,
                    hasCredentials,
                    activatedAt,
                    serverId);
        }

        public long id() {
            return fencingToken.connectionId();
        }
    }

    /** A connection without its settings, so one that this server cannot read stops no reader. */
    public record ConnectionView(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            @Nullable String providerAccountId,
            @Nullable String displayName) {
        public boolean active() {
            return state == ConnectionState.ACTIVE;
        }
    }

    public record AccountWorkspace(long workspaceId, String providerAccountId) {}
}
