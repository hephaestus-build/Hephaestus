package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;

/**
 * Slack team ownership, its bot and the connection state. Only active workspaces can supply sources for sync and
 * review.
 */
@NamedInterface(name = "api", propagate = false)
public interface SlackBindings {
    List<IntegrationRef> findActiveRefs(long workspaceId);

    Optional<String> findActiveTeamId(long workspaceId);

    /** The installation default applies when no connection holds data or the connection has no override. */
    int retentionDays(long workspaceId);

    /** A team names a workspace only when exactly one active connection owns it. */
    Optional<Long> resolveWorkspaceId(String teamId);

    /** When the workspace's active connection last became active; empty when no record names the time. */
    Optional<Instant> activeSince(long workspaceId);

    /** Channel consent also requires that the installed team matches the route. */
    Optional<Long> resolveChannelWorkspaceId(String teamId);

    /**
     * The bot user ({@code U…}) of the workspace's active Slack connection. It is read from the connection each time, so
     * every server knows a new bot as soon as the workspace connects again. Empty without an active connection.
     */
    Optional<String> findBotUserId(long workspaceId);

    /**
     * Runs {@code work} while the workspace's Slack connection is ACTIVE for {@code teamId}, so a disconnect erases
     * what it wrote.
     *
     * @return what {@code work} returned; empty when the connection ended
     */
    <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work);
}
