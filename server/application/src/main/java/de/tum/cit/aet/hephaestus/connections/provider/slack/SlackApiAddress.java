package de.tum.cit.aet.hephaestus.connections.provider.slack;

/** Where the server reaches the Slack API. Every Slack client uses this one address. */
public interface SlackApiAddress {
    /** The origin, without a trailing slash. */
    String apiBase();
}
