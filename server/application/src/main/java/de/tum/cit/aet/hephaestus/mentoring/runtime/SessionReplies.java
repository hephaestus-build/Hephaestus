package de.tum.cit.aet.hephaestus.mentoring.runtime;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Sends a personal session's answer in a direct message of a tool. The end of the action returns to the session as a receipt. */
public interface SessionReplies {
    /**
     * @param message the name of the answer in the session: {@code reply:<number>}, or {@code reply:<person>:<number>}
     *     when the personal session of another person took it over
     * @param key the key that the session wrote before the call. The same key sends once.
     * @param connection the tool's own name for the connection, such as a Slack team
     * @param answers the message that it answers
     * @param thread the thread that this message is in, or null
     * @param text the answer
     */
    record Reply(
            String message,
            String key,
            String connection,
            String channel,
            String answers,
            @Nullable String thread,
            String text) {}

    /** The delivery, as {@code runtime/src/contract/session.ts} gives it. */
    JsonNode reply(long workspaceId, long accountId, Reply reply);

    /**
     * The session no longer has an answer that a tool can have or that waits. It is not sent any more, or it goes from
     * the tool. An answer that arrives after this call is refused. A second call changes nothing.
     */
    void removed(long workspaceId, long accountId, String message);
}
