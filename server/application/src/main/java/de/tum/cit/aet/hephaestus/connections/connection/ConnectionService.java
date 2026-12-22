package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads connections for Connections itself and for the Mentor. Each change to a connection has its own class. */
@Service
@RequiredArgsConstructor
public class ConnectionService {
    private final ConnectionRepository connectionRepository;
    private final CredentialReader credentialReader;
    private final ActiveScmConnections activeScm;

    @Transactional(readOnly = true)
    public Optional<Connection> findActive(long workspaceId, IntegrationKind kind) {
        return connectionRepository.findActive(workspaceId, kind);
    }

    @Transactional(readOnly = true)
    public List<Connection> findActiveConnections(long workspaceId, IntegrationKind kind) {
        return connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspaceId, IntegrationState.ACTIVE, List.of(kind));
    }

    /**
     * Ids of every workspace with a Connection of the given kind in one of the states — the fan-out a periodic sync
     * scheduler iterates so a freshly connected workspace is picked up even before it has mirrored any data.
     */
    @Transactional(readOnly = true)
    public List<Long> findWorkspaceIdsWithConnection(IntegrationKind kind, IntegrationState... states) {
        List<Long> ids = new ArrayList<>();
        for (IntegrationState state : states) {
            ids.addAll(connectionRepository.findWorkspaceIdsByKindAndState(kind, state));
        }
        return ids;
    }

    /**
     * Kind of the workspace's SCM Connection. The invariant is "one workspace, one
     * SCM provider" — if both ACTIVE rows exist that's corrupt data and we fail loud.
     */
    @Transactional(readOnly = true)
    public Optional<IntegrationKind> findActiveProviderKind(long workspaceId) {
        return activeScm.kind(workspaceId);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitHubAppConfig> findActiveGitHubAppConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitHubAppConfig)
                .map(c -> (ConnectionConfig.GitHubAppConfig) c);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitHubPatConfig> findActiveGitHubPatConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitHubPatConfig)
                .map(c -> (ConnectionConfig.GitHubPatConfig) c);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionConfig.GitLabConfig> findActiveGitLabConfig(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .map(Connection::getConfig)
                .filter(c -> c instanceof ConnectionConfig.GitLabConfig)
                .map(c -> (ConnectionConfig.GitLabConfig) c);
    }

    /**
     * Decrypts the stored {@link BearerToken} for the workspace's ACTIVE Connection,
     * if any. A credential the configured keys cannot read surfaces as {@link CredentialUnreadableException}.
     * That exception leaves a joined transaction committable, so a batch over every workspace can skip
     * the unreadable one and still return the others.
     */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind) {
        return connectionRepository
                .findActive(workspaceId, kind)
                .flatMap(credentialReader::credentialsOf)
                .flatMap(b -> b instanceof BearerToken bt ? Optional.of(bt) : Optional.empty());
    }

    /**
     * The Connection by id within its workspace, regardless of state. Deactivation-time cleanup
     * (e.g. tearing down a vendor webhook) runs after the row left ACTIVE, so {@link #findActive}
     * can no longer resolve it.
     */
    @Transactional(readOnly = true)
    public Optional<Connection> findInWorkspace(long workspaceId, long connectionId) {
        return connectionRepository.findByIdAndWorkspaceId(connectionId, workspaceId);
    }

    /** Resolves by connection id, then instance key, then active connection. */
    @Transactional(readOnly = true)
    public Optional<Connection> findReferenced(IntegrationRef ref) {
        if (ref.connectionId() != null) {
            return connectionRepository
                    .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                    .filter(c -> c.getKind() == ref.kind());
        }
        if (ref.instanceKey() != null) {
            return connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(
                    ref.workspaceId(), ref.kind(), ref.instanceKey());
        }
        return connectionRepository.findActive(ref.workspaceId(), ref.kind());
    }

    /**
     * Decrypts the stored {@link BearerToken} of one Connection regardless of state. Empty once
     * credentials were purged (the UNINSTALLED transition).
     */
    @Transactional(readOnly = true)
    public Optional<BearerToken> findBearerToken(long workspaceId, long connectionId) {
        return connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .flatMap(credentialReader::credentialsOf)
                .flatMap(b -> b instanceof BearerToken bt ? Optional.of(bt) : Optional.empty());
    }
}
