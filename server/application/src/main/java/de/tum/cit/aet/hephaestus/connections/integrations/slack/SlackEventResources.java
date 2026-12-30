package de.tum.cit.aet.hephaestus.connections.integrations.slack;

/** What a stored Slack event keeps about its message, beside the content. */
public interface SlackEventResources {
    /** A message by its channel and its own {@code ts}, which stays the same through its edits. */
    static String source(String channelId, String ts) {
        return "message:" + channelId + "/" + ts;
    }
}
