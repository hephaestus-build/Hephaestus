package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import org.springframework.modulith.NamedInterface;

/** Ends a connection whose bot token Slack has ended. */
@NamedInterface(name = "spi", propagate = false)
public interface SlackRemoval {
    /**
     * Ends the connection of the event's workspace and erases its data, only when Slack confirms that the stored bot
     * token has ended.
     */
    void onUninstall(String teamId, String eventType, String eventId);

    /**
     * Starts the check of {@link #onUninstall} without a notice, because Slack answered a call that {@code refused} has
     * ended. Does nothing when the workspace's active connection stores another token by now.
     */
    void onEndedToken(long workspaceId, BearerToken refused);
}
