package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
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

    private Bound bind(Receiver receiver) {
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
            var integration = one(providers.stream()
                    .filter(p -> provider.equals(p.provider()))
                    .toList());
            var endpoint = one(transports.stream()
                    .filter(t -> provider.equals(t.provider()))
                    .toList());
            var transport =
                    endpoint.bind(receiver, server, origin, team, version, connection.getAllowedActions(), credential);
            var identity = transport.principal();
            if (identity.server() != server
                    || !identity.integration().equals(provider)
                    || !identity.team().equals(team))
                throw new SecurityException("Transport bound to a different connection");
            return new Bound(
                    new ConnectionClient(
                            receiver, transport, integration.connect().reads()),
                    kind.name(),
                    version);
        }));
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
    public <T, P> SyncRun<T, P> sync(Receiver receiver, Function<String, SyncRun.Coverage<T, P>> selections) {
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
                selections);
    }
}
