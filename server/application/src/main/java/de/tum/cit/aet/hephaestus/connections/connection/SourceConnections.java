package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.List;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Which GitHub or GitLab connection the work of a workspace comes from. It gives no credential. */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface SourceConnections {
    /**
     * The active connection of the workspace. Empty when it has none.
     *
     * @throws IllegalStateException when two are active, which the database refuses
     */
    Optional<SourceConnection> findActive(long workspaceId);

    /** The same connection for a caller that serves one provider. Empty when the active one is of another kind. */
    default Optional<SourceConnection> findActive(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId).filter(source -> source.kind() == kind);
    }

    /**
     * Whether the active connection of this kind has a stored token. The workspace itself can be suspended.
     *
     * @throws CredentialUnreadableException if the keys of this server cannot read the token
     */
    boolean hasToken(long workspaceId, IntegrationKind kind);

    /** The named connection of the workspace in any state. Sync status shows a disconnected one too. */
    Optional<SourceConnection> find(long workspaceId, long connectionId);

    /**
     * Every connection of the workspace in any state, the last activated one first. The erasure of a workspace also
     * covers what an ended one left.
     */
    List<SourceConnection> findAll(long workspaceId);

    /**
     * The active connection of the workspace, or the one activated last when all are disconnected: what a disconnected
     * workspace still monitors comes from it.
     *
     * @throws IllegalStateException when two are active, which the database refuses
     */
    default Optional<SourceConnection> findLastActive(long workspaceId) {
        return findActive(workspaceId).or(() -> findAll(workspaceId).stream().findFirst());
    }
}
