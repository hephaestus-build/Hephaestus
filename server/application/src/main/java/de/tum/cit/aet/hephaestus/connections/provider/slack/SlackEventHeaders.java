package de.tum.cit.aet.hephaestus.connections.provider.slack;

/** What a stored Slack event keeps about its message, beside the content. Stored rows carry these names, so they stay. */
public interface SlackEventHeaders {
    /** The message that a handled event holds, as {@code <channel>/<ts>}. */
    String SOURCE = "Hephaestus-Slack-Source";

    /** The verified author of the message that an event changes, when the change does not name the author. */
    String SOURCE_AUTHOR = "Hephaestus-Slack-Source-Author";
}
