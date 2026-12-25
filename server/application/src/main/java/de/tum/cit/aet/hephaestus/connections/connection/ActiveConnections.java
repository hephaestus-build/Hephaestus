package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * The active GitHub or GitLab connection of a workspace. It gives no credential. {@link RecordedConnections} answers
 * for the ended ones too.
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

    /** Whether Hephaestus stores a webhook of this connection. */
    boolean hasWebhook(long workspaceId, long connectionId);
}
