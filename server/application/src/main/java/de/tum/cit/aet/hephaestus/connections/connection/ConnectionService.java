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

    /** The connection that the reference names, whatever its state. */
    @Transactional(readOnly = true)
    public Optional<Connection> findReferenced(IntegrationRef ref) {
        return connectionRepository
                .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                .filter(c -> c.getKind() == ref.kind());
    }

    /** The workspace's connection to this account at the provider, whatever its state. */
    @Transactional(readOnly = true)
    public Optional<Connection> findByInstanceKey(long workspaceId, IntegrationKind kind, String instanceKey) {
        return connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, instanceKey);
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
