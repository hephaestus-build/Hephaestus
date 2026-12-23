package de.tum.cit.aet.hephaestus.connections.provider.slack;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import java.util.Optional;

/** Which Slack team a workspace uses, its bot, and how long it keeps messages. */
public interface SlackConnections {
    /**
     * Whether Slack refuses the token of the active connection without saying that it ended. Then {@link
     * ConnectionQueries#findActiveRefs} names no connection, but a later answer of Slack can bring it back.
     */
    boolean refusesToken(long workspaceId);

    Optional<String> findActiveTeamId(long workspaceId);

    /** The installation default applies when no connection holds data or the connection has no override. */
    int retentionDays(long workspaceId);

    /** A team names a workspace only when exactly one active connection owns it. */
    Optional<Long> resolveWorkspaceId(String teamId);

    /**
     * The bot user ({@code U…}) of the workspace's active Slack connection. It is read from the connection each time, so
     * every server knows a new bot as soon as the workspace connects again. Empty without an active connection.
     */
    Optional<String> findBotUserId(long workspaceId);

    /**
     * The active connection of the team as it is now, for a write that {@link ConnectionLocks#share} admits later. Empty
     * when the workspace has no active connection of this team.
     */
    Optional<ConnectionFencingToken> findGrant(long workspaceId, String teamId);
}
