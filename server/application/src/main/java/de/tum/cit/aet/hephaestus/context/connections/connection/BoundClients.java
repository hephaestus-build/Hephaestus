package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
    private final ObjectProvider<ConnectionUpkeep> upkeep;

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

    private Grant snapshot(Receiver receiver, Use use) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!workspaces.holdActive(receiver.workspaceId())) throw new SecurityException("Inactive workspace");
            var connection = connections
                    .findByIdAndWorkspaceId(receiver.connectionId(), receiver.workspaceId())
                    .filter(row -> row.getState() == ConnectionState.ACTIVE && (use == Use.REMOVE || !row.isPaused()))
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
                    credential);
        }));
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A provider request must run outside the transaction");
    }

    private enum Use {
        READ,
        SYNC,
        WRITE,
        REMOVE
    }

    private boolean holds(Grant grant, Use use) {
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
        if (use == Use.WRITE) return false;
        // A sync rechecks each selection at save. Ordinary reads can outlive a token inspection
        // only if the grant is intact and the token metadata actually changed.
        return connections
                .findByIdAndWorkspaceId(receiver.connectionId(), receiver.workspaceId())
                .filter(row -> !row.isPaused()
                        && Objects.equals(row.getServerId(), grant.server())
                        && sameSettings(grant.config(), row.getConfig())
                        && grant.team().equals(Objects.requireNonNullElse(row.getProviderAccountId(), ""))
                        && grant.origin().toString().equals(row.getOrigin())
                        && (use == Use.SYNC
                                || !Objects.equals(
                                        grant.config().tokenMetadata(),
                                        row.getConfig().tokenMetadata())))
                .isPresent();
    }

    private static boolean sameSettings(ConnectionConfig original, ConnectionConfig current) {
        return original.equals(current)
                || (original.renewsToken() && original.withTokenMetadata(null).equals(current.withTokenMetadata(null)));
    }

    private void check(Grant grant, Use use) {
        outside();
        transactions.executeWithoutResult(status -> {
            if (!holds(grant, use)) throw new SecurityException("The connection grant changed");
        });
    }

    private Bound bind(Receiver receiver, Use use) {
        outside();
        var grant = snapshot(receiver, use);
        if (grant.credential().orElse(null) instanceof CredentialBundle.OAuthToken token
                && grant.config().renewsToken()
                && upkeep.getObject()
                        .refreshExpired(
                                receiver.workspaceId(),
                                new ConnectionFencingToken(
                                        receiver.connectionId(),
                                        grant.config().kind(),
                                        grant.version().lifecycle(),
                                        grant.version().credential()),
                                token.expiresAt())) {
            var stored = snapshot(receiver, use);
            if (stored.version().equals(grant.version())) throw new ExpiredCredentialException();
            var next = replacement(grant, stored);
            var renewed = prepare(next, use);
            check(next, use);
            return renewed;
        }
        var bound = prepare(grant, use);
        if (Boolean.TRUE.equals(transactions.execute(status -> holds(grant, use)))) return bound;

        // A token can rotate during the provider identity check. The caller has not used the client yet.
        var next = replacement(grant, snapshot(receiver, use));
        var renewed = prepare(next, use);
        if (!bound.client().principal().equals(renewed.client().principal()))
            throw new SecurityException("The connection principal changed");
        check(next, use);
        return renewed;
    }

    private static Grant replacement(Grant grant, Grant next) {
        if (next.version().lifecycle() != grant.version().lifecycle()
                || next.version().credential() <= grant.version().credential()
                || next.server() != grant.server()
                || !next.team().equals(grant.team())
                || !next.kind().equals(grant.kind())
                || !next.origin().equals(grant.origin())
                || !sameSettings(grant.config(), next.config()))
            throw new SecurityException("The connection grant changed");
        return next;
    }

    private Bound prepare(Grant grant, Use use) {
        var receiver = grant.receiver();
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
                grant.credential(),
                use == Use.REMOVE ? ConnectionPurpose.PERSON_ERASURE : ConnectionPurpose.WORK);
        var identity = transport.principal();
        if (identity.server() != grant.server()
                || !identity.integration().equals(grant.provider())
                || !identity.team().equals(grant.team()))
            throw new SecurityException("Transport bound to a different connection");
        var checked = new Transport() {
            @Override
            public Principal principal() {
                return identity;
            }

            private void authorize(boolean read) {
                check(grant, read ? use : Use.WRITE);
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
        return bind(receiver, Use.READ).client();
    }

    @Override
    public ConnectionClient openForRemoval(Receiver receiver) {
        return bind(receiver, Use.REMOVE).client();
    }

    @Override
    public <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections) {
        var bound = bind(receiver, Use.SYNC);
        return new SyncRun<>(
                bound.client(),
                bound.grant().version(),
                new SyncRun.Transactions() {
                    @Override
                    public <R> R commit(ConnectionVersion version, Supplier<R> change) {
                        return Objects.requireNonNull(transactions.execute(status -> {
                            if (!version.equals(bound.grant().version()) || !holds(bound.grant(), Use.SYNC))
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
