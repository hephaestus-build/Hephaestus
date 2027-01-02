package de.tum.cit.aet.hephaestus.context.evidence;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the conversations of Hephaestus hold of a source. Whoever erases the source says so here in the same transaction,
 * and every session then forgets it. A restore repeats each call with its recorded time.
 */
public interface ConversationCopies {
    /**
     * A connection ended: what people wrote over it goes, with the addresses of their messages.
     *
     * @param account the workspace of the tool that messages name, or null when no message came over the connection
     */
    void forgetTool(long workspaceId, long connectionId, @Nullable String account);

    /** What a person wrote after {@code at}, over a later connection, stays. */
    void forgetTool(long workspaceId, String account, Instant at);

    /** {@code message} is the id that the tool gave the deleted message in {@code channel}. No answer to it leaves. */
    void forgetMessage(long workspaceId, String account, String channel, String message, Instant at);

    /**
     * Ends what can repeat a source, such as a channel, that a tool showed since {@code from}.
     *
     * @return the end of the time, which a restore repeats with {@link #forgetLooks(long, Instant, Instant)}
     */
    Instant forgetLooks(long workspaceId, Instant from);

    /**
     * As {@link #forgetLooks(long, Instant)}, and the comments on shared work lose these words too.
     *
     * @param written the items whose words go, and since when each had them
     */
    Instant forgetLooks(long workspaceId, Instant from, Map<Long, Instant> written);

    void forgetLooks(long workspaceId, Instant from, Instant to);

    /**
     * Ends what can repeat these items, also on shared work. What rests only on other items stays.
     *
     * @return the end of the time, which a restore repeats with {@link #forgetItems(long, Set, Instant, Instant)}
     */
    Instant forgetItems(long workspaceId, Set<Long> items, Instant from);

    void forgetItems(long workspaceId, Set<Long> items, Instant from, Instant to);
}
