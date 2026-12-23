package de.tum.cit.aet.hephaestus.connections.provider.slack;

/** What a stored Slack event keeps about its message, beside the content. Stored rows carry these names, so they stay. */
public interface SlackEventHeaders {
    /**
     * Which message an event brings, edits or deletes, as {@link #source} writes it. So a deletion ends the events of its
     * message, and a message that is handled late finds the edits and the deletion that arrived after it.
     */
    String SOURCE = "Hephaestus-Slack-Source";

    /** The verified author of the message that an event changes, when the change does not name the author. */
    String SOURCE_AUTHOR = "Hephaestus-Slack-Source-Author";

    /** A message by its channel and its own {@code ts}, which stays the same through its edits. */
    static String source(String channelId, String ts) {
        return channelId + "/" + ts;
    }
}
