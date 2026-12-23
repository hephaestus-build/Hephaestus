package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery.MonitoredRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAdmins;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Replaces the token that an admin entered for a connection, and keeps everything else of the connection. The provider
 * must confirm the new token first, because the token that it replaces is lost.
 */
@ConditionalOnServerRole
@Service
public class ConnectionTokenReplacement {

    private static final Logger log = LoggerFactory.getLogger(ConnectionTokenReplacement.class);

    private final ConnectionRepository connections;
    private final ReplaceToken replaceToken;
    private final TokenChecks checks;
    private final RepositoryMonitorQuery monitors;
    private final WorkspaceLocks workspaces;
    private final WorkspaceAdmins admins;
    private final ConfigAuditPort configAudit;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public ConnectionTokenReplacement(
            ConnectionRepository connections,
            ReplaceToken replaceToken,
            TokenChecks checks,
            RepositoryMonitorQuery monitors,
            WorkspaceLocks workspaces,
            WorkspaceAdmins admins,
            ConfigAuditPort configAudit,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.connections = connections;
        this.replaceToken = replaceToken;
        this.checks = checks;
        this.monitors = monitors;
        this.workspaces = workspaces;
        this.admins = admins;
        this.configAudit = configAudit;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * The provider answers between two transactions, so the write admits the token only for the credential that the
     * first one saw. The old token may be one that the server can no longer read, since this is the way out of that.
     */
    public void replace(long workspaceId, long connectionId, String token, long accountId) {
        Target target = Objects.requireNonNull(transactions.execute(status -> target(workspaceId, connectionId)));
        IntegrationKind kind = target.kind();
        checks.requireConfirmed(
                kind,
                new Question(target.serverUrl(), token, target.accountId(), target.monitored()),
                "kept the stored one");
        transactions.executeWithoutResult(status -> {
            // The workspace before the connection, as a purge locks them. A suspended workspace takes no new token.
            if (!workspaces.holdActive(workspaceId)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This workspace is no longer active, so Hephaestus kept the stored token. If the workspace is suspended, resume it and try again.");
            }
            // The role was checked when the request came, and it can have changed while the provider answered.
            admins.require(workspaceId, accountId);
            BearerTokenReplacement replacement = replaceToken
                    .replace(
                            workspaceId,
                            new BearerToken(token, null),
                            target.fence(),
                            Cause.credentialReplaced(connectionId, accountId))
                    .orElseThrow(ConnectionTokenReplacement::changedMeanwhile);
            // rotatedAt is what makes this row exist at all: a new token leaves every other component identical, and
            // ConfigAuditRecorder drops an update whose diff is empty.
            configAudit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.WORKSPACE_TOKEN,
                    workspaceId,
                    workspaceId,
                    new TokenSnapshot(connectionId, replacement.replacedExisting(), kind.name(), null),
                    new TokenSnapshot(connectionId, true, kind.name(), clock.instant())));
            log.info(
                    "Replaced a connection token: workspaceId={}, connectionId={}, kind={}",
                    workspaceId,
                    connectionId,
                    kind);
        });
    }

    private static ResponseStatusException changedMeanwhile() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The connection changed while Hephaestus checked the token. Reload the page and try again.");
    }

    private Target target(long workspaceId, long connectionId) {
        Connection connection = connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", Long.toString(connectionId)));
        if (connection.getConfig().credentialUse() != ConnectionConfig.CredentialUse.PASTED) {
            throw new ConnectionModeConflictException(
                    "This connection gets its access from the provider. It has no token that you can replace.");
        }
        if (connection.getState() != ConnectionState.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This connection is not active. Connect the integration again.");
        }
        // A tool with one server has no address in its settings, and still names the server here.
        String serverUrl = connection
                .getConfig()
                .sourceNamespace(connection.getKind())
                .map(PersonSourceNamespace::serverUrl)
                .orElseThrow(() -> {
                    String provider = connection.getKind().displayName();
                    return new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "This connection names no " + provider + " server. Disconnect it, then connect " + provider
                                    + " again.");
                });
        return new Target(
                connection.getKind(),
                serverUrl,
                connection.getProviderAccountId(),
                monitored(connection),
                connection.fencingToken());
    }

    /** Repositories that are unavailable now do not count, because one that is gone would block every new token. */
    private List<Long> monitored(Connection connection) {
        if (connection.getKind().family() != IntegrationFamily.SCM) return List.of();
        return monitors.available(connection.getWorkspaceId()).stream()
                .map(MonitoredRepository::nativeId)
                .toList();
    }

    /** The connection that the provider checks the new token for, and the credential that the write may replace. */
    private record Target(
            IntegrationKind kind,
            String serverUrl,
            @Nullable String accountId,
            List<Long> monitored,
            ConnectionFencingToken fence) {}

    /** Presence of a stored token, never the token itself. */
    public record TokenSnapshot(
            long connectionId,
            boolean tokenSet,
            @Nullable String providerKind,
            @Nullable Instant rotatedAt) implements ConfigAuditSnapshot {}
}
