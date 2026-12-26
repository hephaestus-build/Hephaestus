package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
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
     * serves the erasure, the retention, the export and the changes of stored messages. No answer permits to store a new
     * message: that needs {@link ActiveConnections.MessageTeams}.
     */
    @NamedInterface(name = "connection", propagate = false)
    interface MessageHistory {
        /** The team of the active connection, else of the removed one whose messages are still stored. */
        Optional<String> findStoredTeamId(long workspaceId);

        /**
         * The workspace that stores the messages of this team: the one with the only active connection, else the one that
         * keeps the messages of a removed connection until their erasure.
         */
        Optional<Long> findStoredWorkspaceId(String teamId);

        /** For each team, the workspaces that ever had a connection to it, also after the erasure. Others are absent. */
        Map<String, List<Long>> findWorkspaceIdsByTeam(Collection<String> teamIds);

        /** The installation default applies when no connection holds messages or the connection has no override. */
        int retentionDays(long workspaceId);
    }
}
