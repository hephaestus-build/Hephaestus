package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * Lets a caller write only while its connection stays as it is. Each method shares the row of the workspace, waits for
 * the row of the connection, compares what is stored then, and holds both rows until the caller's transaction ends. It needs
 * that transaction. {@link #shareActive} locks only the connection.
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
     * May I write data of this connection? The same comparison as {@link #hold}, and the workspace must be active. Writers
     * of one connection do not wait for each other. A disconnect and a new credential wait for them. A transaction that
     * shares the row must not then {@link #hold} or update it: two of them would wait for each other.
     */
    boolean share(long workspaceId, ConnectionFencingToken fencingToken);

    /**
     * As {@link #share}, for a write that cannot go on without its connection.
     *
     * @throws ConnectionEndedException where {@link #share} answers {@code false}
     */
    void requireShare(long workspaceId, ConnectionFencingToken fencingToken);

    /** As {@link #share}, returning the locked revision for callers that also check configuration changes. */
    Optional<Long> shareRevision(long workspaceId, ConnectionFencingToken fencingToken);

    /**
     * As {@link #share}, but it never waits: {@code false} also while another transaction changes the workspace or the
     * connection. For a caller that already holds rows which the end of a connection waits for.
     */
    boolean tryShare(long workspaceId, ConnectionFencingToken fencingToken);

    /**
     * Is the connection with this number still active? It shares only the row of the connection, so a disconnect waits for
     * the caller. The credential can have changed, and the workspace can be suspended.
     */
    boolean shareActive(long workspaceId, long connectionId);

    /**
     * May I change what is stored of {@code providerAccountId}? True while its connection is active, and after a removal while
     * its data waits for the erasure. The workspace can be suspended. New data needs {@link #share}.
     */
    boolean shareStored(long workspaceId, IntegrationKind kind, String providerAccountId);

    /**
     * For a caller that read nothing before: the sole active connection of the kind. Empty when there is none, or when
     * that connection ended during the wait.
     */
    Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind);

    /** Locks the named active connection and returns its current grant. */
    Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind, long connectionId);

    /** Repository sync writes under the connection that supplied the data. The caller must hold a transaction. */
    @NamedInterface(name = "connection", propagate = false)
    interface RepositorySourceLocks {
        /** Locks the active source while its monitor records the provider that issued the native ID. */
        Optional<Long> lockServerId(long workspaceId, long connectionId);

        /** Waits for the connection and checks the credential and its generation on the locked row. */
        Optional<RepositorySources.Answer> lockRepositoryAnswer(
                long workspaceId,
                long serverId,
                long connectionId,
                long credentialGeneration,
                long lifecycleGeneration);

        /** Stores the path reported for the group of the held grant. Returns its immutable provider ID. */
        Optional<Long> recordGroupPath(long workspaceId, ConnectionFencingToken grant, String path);

        /** Applies a roster under the exact grant that read it. The caller already holds the workspace and accounts. */
        int applyRoster(ProviderSync sync, ConnectionFencingToken grant, ProviderMembers.Update update);
    }
}
