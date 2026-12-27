package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The active connections of a workspace, without credentials. The source control methods select GitHub or GitLab.
 * {@link #findActiveId}, {@link #hasToken} and {@link #hasWebhook} answer for every tool.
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

    /** The number of the active connection of this tool. {@link ConnectionLocks#shareActive} asks again before a write. */
    Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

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

    /** The message teams that are connected now, also when the operator has disabled calls to the tool. */
    @NamedInterface(name = "connection", propagate = false)
    interface MessageTeams {
        /** It is read from the connection each time, so every server knows a new bot as soon as the workspace reconnects. */
        Optional<MessageTeam> findActive(long workspaceId);

        /** A team names a workspace only while exactly one active connection owns it. */
        Optional<Long> findWorkspaceId(String teamId);

        /**
         * Whether a sync, a review or an answer may use the stored messages now. {@link #findActive} also names the team
         * when the answer here is no.
         */
        MessageUse findUse(long workspaceId);
    }

    /**
     * @param team the connected team; null while nothing may use its messages: no team is connected, the workspace is not
     *     active, or the provider refuses the token
     * @param tokenRefused whether the provider refuses the token without saying that the connection ended. A later answer
     *     of the provider can allow the use again, so a caller that can wait does not treat the messages as gone
     */
    @NamedInterface(name = "connection", propagate = false)
    record MessageUse(@Nullable MessageTeam team, boolean tokenRefused) {
        /** The team whose stored messages may be used now. */
        public Optional<MessageTeam> allowed() {
            return Optional.ofNullable(team);
        }
    }

    /**
     * All values come from one read of the connection.
     *
     * @param botUserId the user ID of the app's bot; null when the connection does not know it
     * @param connection the connection as it is now, for a write that {@link ConnectionLocks#share} admits later
     * @param since when it last became active; null when no record names the time
     */
    @NamedInterface(name = "connection", propagate = false)
    record MessageTeam(
            long workspaceId,
            String teamId,
            @Nullable String botUserId,
            ConnectionFencingToken connection,
            @Nullable Instant since) {
        public WorkspaceConnectionRef ref() {
            return new WorkspaceConnectionRef(connection.kind(), workspaceId, teamId, connection.connectionId());
        }
    }

    /**
     * Access for a call to the message provider. Nothing here asks the provider. While the workspace is not active, there
     * is none, except for a {@link ConnectionPurpose} that the provider allows then.
     */
    @NamedInterface(name = "connection", propagate = false)
    interface MessageRequests {
        /** The connection that is active now. */
        Optional<MessageGrant> find(long workspaceId, ConnectionPurpose purpose);

        /** The same for {@link ConnectionPurpose#WORK}. */
        default Optional<MessageGrant> find(long workspaceId) {
            return find(workspaceId, ConnectionPurpose.WORK);
        }

        /** The active connection to this team, if {@code eligible} holds in the same snapshot. */
        Optional<MessageGrant> find(
                long workspaceId, String teamId, ConnectionPurpose purpose, BooleanSupplier eligible);

        /** This connection, while it is active for this team and knows its bot. */
        Optional<MessageGrant> findWithBot(
                long workspaceId, long connectionId, String teamId, ConnectionPurpose purpose);

        /** The active connection to this team, if it knows its bot. */
        Optional<MessageGrant> findWithBot(long workspaceId, String teamId, ConnectionPurpose purpose);
    }

    /**
     * Names a connection in a call. Only the client can read the token.
     *
     * @param lifecycleGeneration changes when the connection ends and starts again, and not with a new token
     * @param botUserId the user ID of the app's bot, which the provider names as the author of its messages; null when the
     *     connection does not know it
     */
    @NamedInterface(name = "connection", propagate = false)
    record MessageGrant(
            long workspaceId,
            long connectionId,
            String teamId,
            long lifecycleGeneration,
            ConnectionPurpose purpose,
            @Nullable String botUserId) {
        /** Whether this user is the app's bot. A missing user or an unknown bot is not. */
        public boolean isBot(@Nullable String userId) {
            return userId != null && userId.equals(botUserId);
        }
    }
}
