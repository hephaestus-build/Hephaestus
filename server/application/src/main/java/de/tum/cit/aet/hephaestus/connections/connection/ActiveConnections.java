package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The active connections of a workspace, without credentials. The source control methods select GitHub or GitLab.
 * {@link ActiveConnections.ConnectionStatus} reports the connection settings of every tool.
 * {@link RecordedConnections} answers for the ended connections too.
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface ActiveConnections {
    /** All active repository sources with matching settings. No source is preferred. */
    List<ActiveConnection> activeSources(long workspaceId);

    /** The sole active source. Empty when a choice is required. */
    Optional<ActiveConnection> findActive(long workspaceId);

    /** The sole active source of this kind. */
    Optional<ActiveConnection> findActive(long workspaceId, IntegrationKind kind);

    /** The named source while it is active in this workspace. */
    Optional<ActiveConnection> findActive(long workspaceId, long connectionId);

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

    /** The named source if it can serve requests now. */
    Optional<ActiveConnection> findForRequests(long workspaceId, long connectionId);

    /** Whether requests of the workspace still run on this connection and this credential. */
    default boolean isCurrent(long workspaceId, ConnectionFencingToken fencingToken) {
        return findForRequests(workspaceId, fencingToken.connectionId())
                .filter(source -> source.fencingToken().equals(fencingToken))
                .isPresent();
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

        /** The named import only. A refusal of a different credential cannot pause it. */
        MessageUse findUse(long workspaceId, long connectionId);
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
            @Nullable Instant since,
            @Nullable String teamUrl) {
        public MessageTeam(
                long workspaceId,
                String teamId,
                @Nullable String botUserId,
                ConnectionFencingToken connection,
                @Nullable Instant since) {
            this(workspaceId, teamId, botUserId, connection, since, null);
        }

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

    /** Connection status for setup, sync and monitoring. No credential leaves this reader. */
    @NamedInterface(name = "connection", propagate = false)
    interface ConnectionStatus {
        /** Confirmed source paths by connection ID for the repository proof gauges. */
        Map<Long, String> activeSourcePaths();

        /**
         * Whether the active connection of this kind has a stored token. The workspace itself can be suspended.
         *
         * @throws CredentialUnreadableException if the keys of this server cannot read the token
         */
        boolean hasToken(long workspaceId, IntegrationKind kind);

        /** Whether this active connection has a stored token, also while the workspace is suspended. */
        boolean hasToken(long workspaceId, long connectionId);

        /** The number of the active connection of this tool. {@link ConnectionLocks#shareActive} asks again before a write. */
        Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

        /** Whether the connection stores a webhook. A disconnected one keeps its webhooks until they are removed. */
        boolean hasWebhook(long workspaceId, long connectionId);
    }
}
