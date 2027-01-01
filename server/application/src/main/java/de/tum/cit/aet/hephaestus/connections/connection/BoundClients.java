package de.tum.cit.aet.hephaestus.connections.connection;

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
    private final TransactionTemplate transactions;
    private final ObjectProvider<ProviderTransport> transports;
    private final ObjectProvider<Integration<?, ?, ?, ?>> providers;

    private record Bound(ConnectionClient client, String kind, ConnectionVersion version) {}

    private record Grant(
            Receiver receiver,
            String kind,
            String provider,
            long server,
            URI origin,
            String team,
            long revision,
            ConnectionVersion version,
            Set<Operation> operations,
            Optional<CredentialBundle> credential) {
        @Override
        public String toString() {
            return "Grant[" + receiver + "]";
        }
    }

    private Grant snapshot(Receiver receiver) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!workspaces.holdActive(receiver.workspaceId())) throw new SecurityException("Inactive workspace");
            var connection = connections
                    .findByIdAndWorkspaceId(receiver.connectionId(), receiver.workspaceId())
                    .filter(row -> row.getState() == ConnectionState.ACTIVE)
                    .orElseThrow(() -> new SecurityException("Inactive connection"));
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
                    kind.name(),
                    provider,
                    server,
                    origin,
                    team,
                    connection.getVersion(),
                    version,
                    Set.copyOf(connection.getAllowedActions()),
                    credential);
        }));
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A provider request must run outside the transaction");
    }

    private void check(Grant grant) {
        outside();
        var receiver = grant.receiver();
        transactions.executeWithoutResult(status -> {
            if (!workspaces.holdActive(receiver.workspaceId())
                    || connections
                            .shareGrant(
                                    receiver.workspaceId(),
                                    receiver.connectionId(),
                                    grant.kind(),
                                    grant.version().lifecycle(),
                                    grant.version().credential())
                            .filter(v -> v == grant.revision())
                            .isEmpty()) throw new SecurityException("The connection grant changed");
        });
    }

    private Bound bind(Receiver receiver) {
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
        check(grant);
        var checked = new Transport() {
            @Override
            public Principal principal() {
                return identity;
            }

            private void authorize() {
                check(grant);
                if (!identity.equals(transport.principal()))
                    throw new SecurityException("The connection principal changed");
            }

            @Override
            public <Q, R> R read(Read<Q, R> operation, Q input) {
                authorize();
                return transport.read(operation, input);
            }

            @Override
            public <Q, R> R change(Change<Q, R> operation, Q input) {
                authorize();
                return transport.change(operation, input);
            }
        };
        return new Bound(
                new ConnectionClient(receiver, checked, integration.connect().reads()), grant.kind(), grant.version());
    }

    private static <T> T one(List<T> matches) {
        if (matches.size() != 1)
            throw new IllegalStateException("Declare one integration and one transport per provider");
        return matches.getFirst();
    }

    @Override
    public ConnectionClient open(Receiver receiver) {
        return bind(receiver).client();
    }

    @Override
    public <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections) {
        var bound = bind(receiver);
        return new SyncRun<>(
                bound.client(),
                bound.version(),
                new SyncRun.Transactions() {
                    @Override
                    public <R> R commit(ConnectionVersion version, Supplier<R> change) {
                        return Objects.requireNonNull(transactions.execute(status -> {
                            if (!workspaces.holdActive(receiver.workspaceId())
                                    || connections
                                            .shareGrant(
                                                    receiver.workspaceId(),
                                                    receiver.connectionId(),
                                                    bound.kind(),
                                                    version.lifecycle(),
                                                    version.credential())
                                            .isEmpty()) throw new SecurityException("The sync grant changed");
                            return change.get();
                        }));
                    }
                },
                pass,
                handle,
                selections);
    }
}
