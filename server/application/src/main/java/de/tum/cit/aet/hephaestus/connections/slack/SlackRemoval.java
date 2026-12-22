package de.tum.cit.aet.hephaestus.connections.slack;

import org.springframework.modulith.NamedInterface;

/** An uninstall or token revocation received from Slack. */
@NamedInterface(name = "api", propagate = false)
public interface SlackRemoval {
    /**
     * Ends the connection of the event's workspace and erases its data, only when Slack confirms that the stored bot
     * token has ended.
     */
    void onUninstall(String teamId, String eventType, String eventId);
}
