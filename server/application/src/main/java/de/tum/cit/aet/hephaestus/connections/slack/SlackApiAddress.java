package de.tum.cit.aet.hephaestus.connections.slack;

import org.springframework.modulith.NamedInterface;

/** Where the server reaches the Slack API. Every Slack client uses this one address. */
@NamedInterface(name = "api", propagate = false)
public interface SlackApiAddress {
    /** The origin, without a trailing slash. */
    String apiBase();
}
