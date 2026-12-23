package de.tum.cit.aet.hephaestus.connections.provider.slack;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The Slack data that stays stored after Slack removed the connection, until its erasure or a reconnect. It serves only
 * the erasure, the retention and the changes of stored data. New content uses {@link SlackConnections}.
 */
public interface SlackStoredConnections extends SlackConnections {
    /** The team of the active connection, else of the removed one whose data is still stored. */
    Optional<String> findStoredTeamId(long workspaceId);

    /**
     * When Slack removed the connection whose data is still stored, or began to refuse its token. Until Slack accepts a
     * token again or the erasure, only a request of the person whom the data is about can use it. Empty while no such
     * connection exists.
     */
    Optional<Instant> removedAt(long workspaceId);

    /**
     * The workspace that keeps the data of a removed connection of the team until its erasure. Only a change to stored
     * data, such as a deletion that Slack sent before the removal, may use it; new content needs an active connection.
     */
    Optional<Long> resolveRemovedWorkspaceId(String teamId);

    /** The workspaces that ever had a connection to one of these teams, for the export and the erasure of a person. */
    List<TeamWorkspace> findWorkspacesOfTeams(Collection<String> teamIds);

    record TeamWorkspace(long workspaceId, String teamId) {}

    /** The workspaces that keep the data of a removed connection until its erasure. */
    List<Long> findRemovedWorkspaceIds();
}
