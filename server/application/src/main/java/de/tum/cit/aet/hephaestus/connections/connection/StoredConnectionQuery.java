package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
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
        return connections.findStored(workspaceId, kind, ConnectionState.ACTIVE).stream()
                .findFirst();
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
        // Each registration has its own random route, so at most one connection has it.
        return webhooks.holders(target, webhookId).stream()
                .filter(holder -> route.equals(holder.route()))
                .findFirst()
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

    /** The connection whose data is stored: the active one, or the latest removed one that waits for its erasure. */
    public Optional<StoredConnection> findStored(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId, kind)
                .or(() -> connections.findViewsAwaitingErasure(workspaceId, kind).stream()
                        .findFirst()
                        .flatMap(removed -> connections.findStored(workspaceId, kind, removed.id())));
    }

    /** The connections of every workspace to these servers, in any state, for the export and the erasure of a person. */
    public List<StoredConnection> findAt(IntegrationKind kind, Collection<String> origins) {
        return origins.isEmpty() ? List.of() : connections.findStoredAt(kind, origins);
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

    /** The only workspace that still stores the data of a removed connection to this account. */
    public Optional<Long> findWorkspaceIdAwaitingErasure(IntegrationKind kind, String providerAccountId) {
        return only(connections.findWorkspaceIdsAwaitingErasure(kind, providerAccountId));
    }

    private static Optional<Long> only(List<Long> workspaceIds) {
        return workspaceIds.size() == 1 ? Optional.of(workspaceIds.getFirst()) : Optional.empty();
    }

    /** The workspaces that ever had a connection to one of these accounts, in any state. */
    public List<AccountWorkspace> findWorkspacesOfAccounts(
            IntegrationKind kind, Collection<String> providerAccountIds) {
        return connections.findWorkspacesOfAccounts(kind, providerAccountIds);
    }

    /** Since when the provider refuses the credential. An earlier release did not record the time. */
    public Optional<Instant> findCredentialRefusedSince(long workspaceId, IntegrationKind kind) {
        return connections.findCredentialRefusedSince(workspaceId, kind);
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
            @Nullable Instant activatedAt) {
        static StoredConnection of(Connection connection) {
            return new StoredConnection(
                    connection.getWorkspaceId(),
                    connection.fencingToken(),
                    connection.getState() == ConnectionState.ACTIVE,
                    connection.getConfig(),
                    connection.hasCredentials(),
                    connection.getActivatedAt());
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
                @Nullable Instant activatedAt) {
            this(
                    workspaceId,
                    new ConnectionFencingToken(id, kind, lifecycleGeneration, credentialGeneration),
                    state == ConnectionState.ACTIVE,
                    config,
                    hasCredentials,
                    activatedAt);
        }

        public long id() {
            return fencingToken.connectionId();
        }
    }

    public record AccountWorkspace(long workspaceId, String providerAccountId) {}
}
