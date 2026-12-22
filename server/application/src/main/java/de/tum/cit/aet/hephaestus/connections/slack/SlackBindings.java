package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;

/** Slack team ownership and connection state. Only active workspaces can supply sources for sync and review. */
@NamedInterface(name = "api", propagate = false)
public interface SlackBindings {
    List<IntegrationRef> findActiveRefs(long workspaceId);

    Optional<String> findActiveTeamId(long workspaceId);

    /** The installation default applies when the connection is inactive or has no override. */
    int retentionDays(long workspaceId);

    /** A team names a workspace only when exactly one active connection owns it. */
    Optional<Long> resolveWorkspaceId(String teamId);

    /** Channel consent also requires that the installed team matches the route. */
    Optional<Long> resolveChannelWorkspaceId(String teamId);

    /**
     * Runs {@code work} while the workspace's Slack connection is ACTIVE for {@code teamId}, so a disconnect erases
     * what it wrote.
     *
     * @return what {@code work} returned; empty when the connection ended
     */
    <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work);

    /**
     * {@code verified}, with the retention and the streams of {@code current} if both are of one team. Slack does not
     * know these two: the workspace sets them.
     */
    static ConnectionConfig keepingSettings(ConnectionConfig current, ConnectionConfig verified) {
        var held = (SlackConfig) current;
        var fresh = (SlackConfig) verified;
        if (fresh.teamId() == null || !fresh.teamId().equals(held.teamId())) return fresh;
        return new SlackConfig(
                fresh.teamId(),
                fresh.botUserId(),
                fresh.botTokenFingerprint(),
                fresh.teamName(),
                held.retentionDays(),
                held.enabledStreams());
    }
}
