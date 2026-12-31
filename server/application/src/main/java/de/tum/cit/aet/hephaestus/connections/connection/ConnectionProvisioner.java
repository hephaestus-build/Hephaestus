package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
@Component
@RequiredArgsConstructor
public class ConnectionProvisioner implements ConnectionProvisioning {
    private final ConnectionRepository connectionRepository;
    private final Clock clock;
    private final ConnectionLifecycle connectionLifecycle;
    private final StoreCredential credentials;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ProviderResourceAdoption adoption;
    private final WorkspaceNamespaceErasure namespaces;
    private final WorkspaceRoots roots;
    private final NamespaceErasureConnectionRepository erasedAtPurge;

    @Override
    @Transactional
    public long withToken(
            long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId) {
        return storeToken(workspaceId, config, displayName, token, correlationId, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long addSource(
            long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId) {
        if (config.connectedGroupId() == null) throw new IllegalArgumentException("Expected a verified group");
        return storeToken(workspaceId, config, displayName, token, correlationId, false);
    }

    private long storeToken(
            long workspaceId,
            ConnectionConfig config,
            String displayName,
            String token,
            String correlationId,
            boolean created) {
        if (token.isBlank()) throw new IllegalArgumentException("A connection by token needs the token");
        // The server also provisions workspaces at startup, without a signed-in person.
        var cause = SecurityUtils.getCurrentAccountId()
                .map(account -> Cause.byAccount(
                        "PAT_PROVISIONED", "USER", account, correlationId, "Provisioned token connection"))
                .orElseGet(() -> new Cause(
                        "PAT_PROVISIONED",
                        "SYSTEM",
                        "connection-provisioner",
                        correlationId,
                        "Provisioned token connection"));
        var credential = new BearerToken(token, null);
        // An activation takes the same locks in this order.
        sourceNamespaces.holdBeforeConnection();
        adoption.requireAdoptable(new ConnectionTarget(config.kind(), workspaceId, null), config, credential);
        Connection fresh = new Connection(workspaceId, config.kind(), config);
        fresh.setDisplayName(displayName);
        var workspace = roots.beginConnection(workspaceId);
        if (created && !connectionRepository.findViewsByWorkspaceId(workspaceId).isEmpty()) {
            throw new IllegalStateException("Only a new workspace can choose its first connection");
        }
        AccountType type = created ? workspace.accountType() : AccountType.ORG;
        String accountId = config.tokenAccountId();
        if (accountId != null && type != null) {
            fresh.confirmRoot(new Connection.Root(Long.parseLong(accountId), type, displayName, null));
        }
        Connection connection = connectionLifecycle.connectNew(connectionRepository.save(fresh), cause);
        credentials.store(connection, credential, cause);
        if (created && type == AccountType.ORG) roots.designateRoster(workspaceId, connection.getId());
        return connection.getId();
    }

    @Override
    @Transactional
    public void withInstallation(
            long workspaceId, ConnectionConfig config, @Nullable String displayName, String correlationId) {
        IntegrationKind kind = config.kind();
        String installationId = Objects.requireNonNull(config.providerAccountId());
        String actor = kind.name().toLowerCase(Locale.ROOT) + "-install-" + installationId;
        // The activation registers its namespace before the account is confirmed.
        sourceNamespaces.holdBeforeConnection();
        adoption.requireAdoptable(new ConnectionTarget(kind, workspaceId, null), config, null);

        Connection connection = connectionRepository
                .findByProviderAccount(workspaceId, kind, installationId)
                .orElseGet(() -> {
                    Connection fresh = new Connection(workspaceId, kind, config);
                    fresh.setDisplayName(displayName);
                    return connectionRepository.save(fresh);
                });
        // The account can have a new name since the first bind.
        if (displayName != null && !displayName.isBlank() && !displayName.equals(connection.getDisplayName())) {
            connection.setDisplayName(displayName);
            connection = connectionRepository.save(connection);
        }

        if (connection.getState() == ConnectionState.ACTIVE) return;
        // A connection that ended is refused, and the refusal rolls back what the caller wrote for the bind.
        connectionLifecycle.connectNew(
                connection,
                new Cause(
                        "INSTALL_BIND",
                        kind.name() + "_WEBHOOK",
                        actor,
                        correlationId,
                        "Linked workspace to app installation " + installationId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInstallationRoot(
            long workspaceId, ConnectionConfig config, InstalledAccount account, boolean created) {
        if (account.id() == null || account.login() == null || account.login().isBlank()) return;
        Connection connection = connectionRepository
                .findByProviderAccount(workspaceId, config.kind(), Objects.requireNonNull(config.providerAccountId()))
                .filter(c -> c.getState() == ConnectionState.ACTIVE)
                .filter(c -> Objects.equals(
                        c.getOrigin(), config.sourceOrigin(config.kind()).orElse(null)))
                .orElseThrow();
        long connectionId = connectionRepository.acquireLifecycleLock(connection.getId(), workspaceId);
        AccountType type = account.type() == InstalledAccount.Type.ORGANIZATION ? AccountType.ORG : AccountType.USER;
        // Until erasure removes the organization link, another installation of the same account
        // can still find the workspace that disconnected it. Retry after the link is gone.
        if (connectionRepository.erasingInstallation(
                workspaceId,
                config.kind(),
                Objects.requireNonNull(connection.getOrigin()),
                type,
                account.id(),
                clock.instant())) {
            throw ConnectionDataKeptException.erasing();
        }
        connection.confirmRoot(new Connection.Root(account.id(), type, account.login(), account.managementUrl()));
        if (created && type == AccountType.ORG) roots.designateRoster(workspaceId, connectionId);
        roots.renameAccount(workspaceId, connectionId, account.login());
        // A report for one installation must leave other accounts and token connections alone.
        var replaced = connectionRepository
                .findByWorkspaceIdAndStateAndKindIn(workspaceId, ConnectionState.ACTIVE, List.of(config.kind()))
                .stream()
                .filter(other -> other.getId() != connectionId)
                .filter(other -> other.getConfig().credentialUse() == ConnectionConfig.CredentialUse.IDENTITY)
                .filter(other -> Objects.equals(other.getOrigin(), connection.getOrigin()))
                .filter(other -> other.getRoot() != null
                        && other.getRoot().type() == type
                        && account.id().equals(other.getRoot().nativeId()))
                .toList();
        if (replaced.size() > 1) throw new IllegalStateException("Several installations have the same account");
        ConnectionRepository.unique(replaced)
                .ifPresent(other -> connectionLifecycle.replace(
                        other,
                        new Cause(
                                "REPLACED_BY_INSTALL",
                                "SYSTEM",
                                "connection-provisioner",
                                "install-bind-" + connectionId + "-retire-" + other.getId(),
                                "Replaced by app installation " + config.providerAccountId()),
                        connectionId));
    }

    /** Makes the record of {@link ErasedNamespaces}, which only a server has, so it is written here again. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void leaveLoginToPurge(long workspaceId, IntegrationKind kind) {
        if (namespaces
                .lock(workspaceId)
                .filter(WorkspaceNamespaceErasure.State::personal)
                .isEmpty()) return;
        namespaces.markPending(workspaceId);
        erasedAtPurge.awaitPurge(
                workspaceId,
                connectionRepository.findByWorkspaceIdAndKind(workspaceId, kind).stream()
                        .map(Connection::getId)
                        .toArray(Long[]::new));
    }
}
