package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * Lets a caller write only while its connection stays as it is. Each method shares the row of the workspace, waits for
 * the row of the connection, compares what is stored then, and holds both rows until the caller's transaction ends. It needs
 * that transaction.
 *
 * <p>A caller that changes the row of the workspace locks it for the change before it calls. Two callers that share the
 * row and then change it would deadlock.
 */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionLocks {
    /**
     * May I change this connection? The caller has the row alone. Empty when the grant ended, also when the workspace is
     * connected again, or when it is of another workspace.
     */
    Optional<LockedConnection> hold(long workspaceId, ConnectionFencingToken fencingToken);

    /**
     * May I write data of this connection? The same comparison as {@link #hold}, but writers of one connection do not wait
     * for each other. A disconnect and a new credential wait for them. A transaction that shares the row must not then
     * {@link #hold} or update it: two of them would wait for each other.
     */
    boolean share(long workspaceId, ConnectionFencingToken fencingToken);

    /**
     * For a caller that read nothing before: the newest active connection of the kind. Empty when there is none, or when
     * that connection ended during the wait.
     */
    Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind);
}
