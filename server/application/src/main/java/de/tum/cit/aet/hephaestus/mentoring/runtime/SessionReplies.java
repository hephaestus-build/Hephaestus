package de.tum.cit.aet.hephaestus.mentoring.runtime;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Sends a Mentor's answer in a direct message of a tool. The end of the action returns to the session as a receipt. */
public interface SessionReplies {
    /**
     * @param key the key that the session wrote before the call. The same key sends once.
     * @param connection the tool's own name for the connection, such as a Slack team
     * @param answers the message that it answers
     * @param thread the thread that this message is in, or null
     * @param text the answer
     */
    record Reply(
            String key,
            String connection,
            String channel,
            String answers,
            @Nullable String thread,
            String text) {}

    /** The delivery, as {@code runtime/src/contract/session.ts} gives it. */
    JsonNode reply(long workspaceId, long accountId, Reply reply);
}
