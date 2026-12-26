package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.List;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * The active connections of a workspace, without credentials. The source control methods select GitHub or GitLab.
 * {@link RecordedConnections} answers for the ended connections too.
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface ActiveConnections {
    /**
     * The active connection of the workspace. Empty when it has none.
     *
     * @throws IllegalStateException when two are active, which the database refuses
     */
    Optional<ActiveConnection> findActive(long workspaceId);

    /** The same connection for a caller that serves one provider. Empty when the active one is of another kind. */
    default Optional<ActiveConnection> findActive(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId).filter(source -> source.kind() == kind);
    }

    /** Whether the provider suspends the access of the active connection. The rest of the workspace goes on. */
    default boolean providerSuspended(long workspaceId) {
        return findActive(workspaceId)
                .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .isPresent();
    }

    /**
     * The active connection if this server may ask its provider for the workspace now. Empty also when the workspace is
     * suspended or purged, or when the provider suspends the access. It reads no credential.
     */
    Optional<ActiveConnection> findForRequests(long workspaceId);

    /** Whether requests of the workspace still run on this connection and this credential. */
    default boolean isCurrent(long workspaceId, ConnectionFencingToken fencingToken) {
        return findForRequests(workspaceId)
                .filter(source -> source.fencingToken().equals(fencingToken))
                .isPresent();
    }

    /**
     * Whether the active connection of this kind has a stored token. The workspace itself can be suspended.
     *
     * @throws CredentialUnreadableException if the keys of this server cannot read the token
     */
    boolean hasToken(long workspaceId, IntegrationKind kind);

    /** Whether the connection stores a webhook. A disconnected one keeps its webhooks until they are removed. */
    boolean hasWebhook(long workspaceId, long connectionId);

    /** Document sources for local reads, also when the operator has disabled calls to the tool. */
    @NamedInterface(name = "connection", propagate = false)
    interface DocumentServers {
        List<DocumentServer> findActive(long workspaceId);

        /** The document must belong to this connection, even if another one is active. */
        Optional<DocumentServer> findActive(long workspaceId, long connectionId);
    }

    /** Access for a request to the document server. A caller that waits keeps the grant it got. */
    @NamedInterface(name = "connection", propagate = false)
    interface DocumentRequests {
        List<Long> findActiveWorkspaceIds();

        /** The binding that is active now. A step that waits after this keeps the grant that it got. */
        Optional<DocumentGrant> findActive(long workspaceId);

        /** The binding of the connection that the reference names, while it is the usable one. */
        Optional<DocumentGrant> find(WorkspaceConnectionRef ref);

        /** Whether the connection of the grant still stores the same key and may be used. A replacement is never selected. */
        boolean isCurrent(DocumentGrant grant);

        /** Whether a call for this grant can be made: it is current, and its stored key is readable. */
        boolean isUsable(DocumentGrant grant);

        DocumentGrant require(long workspaceId);
    }

    /** The account and address stay with this number. Only the client can read the key. */
    @NamedInterface(name = "connection", propagate = false)
    record DocumentGrant(long workspaceId, String teamId, String serverUrl, ConnectionFencingToken connection) {
        public WorkspaceConnectionRef ref() {
            return new WorkspaceConnectionRef(connection.kind(), workspaceId, teamId, connection.connectionId());
        }

        public long connectionId() {
            return connection.connectionId();
        }
    }
}
