package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
class BoundClients implements ConnectionClients {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final WorkspaceLocks workspaces;
    private final ConnectionLocks locks;
    private final ObjectProvider<WorkspaceApps> apps;
    private final TransactionTemplate transactions;
    private final ObjectProvider<ProviderTransport> transports;
    private final ObjectProvider<Integration<?, ?, ?, ?>> providers;

    private record Bound(ConnectionClient client, Grant grant) {}

    private record Grant(
            Receiver receiver,
            IntegrationKind kind,
            String provider,
            long server,
            URI origin,
            String team,
            long revision,
            ConnectionConfig config,
            ConnectionVersion version,
            Set<Operation> operations,
            Optional<CredentialBundle> credential) {
        @Override
        public String toString() {
            return "Grant[" + receiver + "]";
        }
    }

    private boolean appAvailable(Receiver receiver, ConnectionConfig config) {
        var id = config.oauthAppId();
        return id == null || apps.getObject().available(receiver.workspaceId(), id);
    }

    private Grant snapshot(Receiver receiver) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!workspaces.holdActive(receiver.workspaceId())) throw new SecurityException("Inactive workspace");
            var connection = connections
                    .findByIdAndWorkspaceId(receiver.connectionId(), receiver.workspaceId())
                    .filter(row -> row.getState() == ConnectionState.ACTIVE)
                    .orElseThrow(() -> new SecurityException("Inactive connection"));
            if (!appAvailable(receiver, connection.getConfig())) throw new SecurityException("The app is unavailable");
            var kind = connection.getKind();
            var provider = kind.path();
            long server = Objects.requireNonNull(connection.getServerId());
            var origin = URI.create(Objects.requireNonNull(connection.getOrigin()));
            var team = Objects.requireNonNullElse(connection.getProviderAccountId(), "");
            var version =
                    new ConnectionVersion(connection.getLifecycleGeneration(), connection.getCredentialsGeneration());
            var credential = credentials.credentialsOf(connection);
            if (credential.isEmpty() && connection.getConfig().credentialUse().carriesRequests())
                throw new SecurityException("Connection credential unavailable");
            return new Grant(
                    receiver,
                    kind,
                    provider,
                    server,
                    origin,
                    team,
                    connection.getVersion(),
                    connection.getConfig(),
                    version,
                    Set.copyOf(connection.getAllowedActions()),
                    credential);
        }));
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A provider request must run outside the transaction");
    }

    private boolean holds(Grant grant, boolean syncing) {
        var receiver = grant.receiver();
        var revision = locks.shareRevision(
                receiver.workspaceId(),
                new ConnectionFencingToken(
                        receiver.connectionId(),
                        grant.kind(),
                        grant.version().lifecycle(),
                        grant.version().credential()));
        if (revision.isEmpty() || !appAvailable(receiver, grant.config())) return false;
        if (revision.orElseThrow() == grant.revision()) return true;
        // A sync checks each selection at the point where it saves that read. A name or permission change
        // does not change the provider grant. A write must use exactly the permission that it checked.
        return syncing
                && connections
                        .findByIdAndWorkspaceId(receiver.connectionId(), receiver.workspaceId())
                        .filter(row -> Objects.equals(row.getServerId(), grant.server())
                                && Objects.equals(row.getConfig(), grant.config())
                                && grant.team().equals(Objects.requireNonNullElse(row.getProviderAccountId(), ""))
                                && grant.origin().toString().equals(row.getOrigin()))
                        .isPresent();
    }

    private void check(Grant grant, boolean syncing) {
        outside();
        transactions.executeWithoutResult(status -> {
            if (!holds(grant, syncing)) throw new SecurityException("The connection grant changed");
        });
    }

    private Bound bind(Receiver receiver, boolean syncing) {
        outside();
        var grant = snapshot(receiver);
        var integration = one(providers.stream()
                .filter(p -> grant.provider().equals(p.provider()))
                .toList());
        var endpoint = one(transports.stream()
                .filter(t -> grant.provider().equals(t.provider()))
                .toList());
        var transport = endpoint.bind(
                receiver,
                grant.server(),
                grant.origin(),
                grant.team(),
                grant.version(),
                grant.operations(),
                grant.credential());
        var identity = transport.principal();
        if (identity.server() != grant.server()
                || !identity.integration().equals(grant.provider())
                || !identity.team().equals(grant.team()))
            throw new SecurityException("Transport bound to a different connection");
        check(grant, syncing);
        var checked = new Transport() {
            @Override
            public Principal principal() {
                return identity;
            }

            private void authorize(boolean read) {
                check(grant, syncing && read);
                if (!identity.equals(transport.principal()))
                    throw new SecurityException("The connection principal changed");
            }

            @Override
            public <Q, R> R read(Read<Q, R> operation, Q input) {
                authorize(true);
                return transport.read(operation, input);
            }

            @Override
            public <Q, R> R change(Change<Q, R> operation, Q input) {
                authorize(false);
                return transport.change(operation, input);
            }
        };
        return new Bound(
                new ConnectionClient(receiver, checked, integration.connect().reads()), grant);
    }

    private static <T> T one(List<T> matches) {
        if (matches.size() != 1)
            throw new IllegalStateException("Declare one integration and one transport per provider");
        return matches.getFirst();
    }

    @Override
    public ConnectionClient open(Receiver receiver) {
        return bind(receiver, false).client();
    }

    @Override
    public <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections) {
        var bound = bind(receiver, true);
        return new SyncRun<>(
                bound.client(),
                bound.grant().version(),
                new SyncRun.Transactions() {
                    @Override
                    public <R> R commit(ConnectionVersion version, Supplier<R> change) {
                        return Objects.requireNonNull(transactions.execute(status -> {
                            if (!version.equals(bound.grant().version()) || !holds(bound.grant(), true))
                                throw new SecurityException("The sync grant changed");
                            return change.get();
                        }));
                    }
                },
                pass,
                handle,
                selections);
    }
}
