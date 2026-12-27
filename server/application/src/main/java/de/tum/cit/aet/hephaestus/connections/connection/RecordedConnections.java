package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The connections that a workspace has or had, for the work that an ended connection leaves: export,
 * erasure, late reports of the provider, and the status of a disconnected one. Work on present data asks
 * {@link ActiveConnections}.
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface RecordedConnections {
    /** The named connection of the workspace in any state. */
    Optional<RecordedConnection> find(long workspaceId, long connectionId);

    /** Every connection of the workspace in any state, the last activated one first. */
    List<RecordedConnection> findAll(long workspaceId);

    /**
     * The active connection of the workspace, or the one activated last when all are disconnected: what a disconnected
     * workspace still monitors comes from it.
     *
     * @throws IllegalStateException when two are active, which the database refuses
     */
    Optional<RecordedConnection> findLastActive(long workspaceId);

    /**
     * The workspace that holds the GitHub App installation, or else the latest that held it. A provider uninstall that
     * follows a disconnect still finds its workspace.
     */
    Optional<Long> findInstallationWorkspaceId(long installationId);

    /** The ended connections of every tool, for the work that the end starts or stops. */
    @NamedInterface(name = "connection", propagate = false)
    interface EndedConnections {
        /** Empty while the connection is active, and when the workspace has none with this number. */
        Optional<EndedConnection> find(long workspaceId, long connectionId);

        /** The same while the connection is still in the life that ended. A connection that came back has a new one. */
        default Optional<EndedConnection> find(ConnectionLifecycleEvent.Deactivated event) {
            return find(event.workspaceId(), event.connectionId())
                    .filter(ended -> ended.lifecycleGeneration() == event.generation());
        }
    }

    /** @param eraseAfter when its data is erased; null when no data waits, for example after an earlier erasure */
    @NamedInterface(name = "connection", propagate = false)
    record EndedConnection(
            long lifecycleGeneration, @Nullable Instant eraseAfter) {}

    /** An ended connection still identifies the people and documents in a mirror. */
    @NamedInterface(name = "connection", propagate = false)
    interface DocumentHistory {
        Optional<DocumentServer> find(long workspaceId, long connectionId);

        /** Search all workspaces for the export or erasure of a person. */
        List<DocumentServer> findAt(Collection<String> origins);
    }

    /** Where a document came from. This value gives no permission to call the server. */
    @NamedInterface(name = "connection", propagate = false)
    record DocumentServer(
            long connectionId,
            long workspaceId,
            boolean active,
            @Nullable String serverUrl,
            @Nullable String origin,
            @Nullable String teamId) {
        /** The team ID, or an empty text when the server named none. Stored identities use the same form. */
        public String providerTeamId() {
            return teamId == null ? "" : teamId;
        }
    }

    /**
     * The messages that stay stored after the provider removed the connection, until their erasure or a reconnect. It
     * serves the erasure, the retention, the export, the changes of stored messages, the Slack settings of a person, and
     * the date of a removal for the Mentor. No answer permits to store a new
     * message: that needs {@link ActiveConnections.MessageTeams}.
     */
    @NamedInterface(name = "connection", propagate = false)
    interface MessageHistory {
        /**
         * The teams whose messages the workspace stores, from one read: the active one first, then the removed ones, the
         * latest erasure date first.
         */
        List<StoredTeam> findStored(long workspaceId);

        /**
         * The workspace that stores the messages of this team: the one with the only active connection, else the only one
         * that keeps the messages of a removed connection until their erasure.
         */
        Optional<Long> findStoredWorkspaceId(String teamId);

        /** Every workspace that has a connected team, or that keeps the messages of a removed one. */
        List<Long> findStoredWorkspaceIds();

        /** For each team, the workspaces that ever had a connection to it, also after the erasure. Others are absent. */
        Map<String, List<Long>> findWorkspaceIdsByTeam(Collection<String> teamIds);

        /**
         * When the provider removed the connection whose messages are still stored, or began to refuse its token. Until the
         * provider accepts a token again or the erasure, only a request of the person whom the messages are about can use
         * them. Empty while no such connection exists.
         */
        Optional<Instant> removedAt(long workspaceId);

        /** The installation default applies when no connection holds messages or the connection has no override. */
        int retentionDays(long workspaceId);
    }

    /** @param removed whether the provider removed the connection, so that its messages wait for their erasure */
    @NamedInterface(name = "connection", propagate = false)
    record StoredTeam(
            long workspaceId,
            long connectionId,
            String teamId,
            @Nullable String displayName,
            boolean removed) {}
}
