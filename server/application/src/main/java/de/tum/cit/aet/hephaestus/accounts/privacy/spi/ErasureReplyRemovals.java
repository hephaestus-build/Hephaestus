package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Takes the Slack replies that a person's erasure froze out of Slack, and says what came of each one. */
@FunctionalInterface
public interface ErasureReplyRemovals {
    /** A frozen reply without an outcome. A failed removal from before {@code recordedAt} answers an earlier request. */
    record Reply(UUID id, String locator, Instant recordedAt) {}

    /**
     * Asks once for the removal of each reply, on the one action that its message has. A repeated call asks again only
     * when that action is gone, for example after a workspace purge. An answer that is still being sent ends first.
     *
     * <p>Joins the caller's transaction. The caller holds no lock on the account or the request, because this waits for
     * an attempt that is ending.
     *
     * @param replies the replies in the order in which they were recorded
     * @param limit how long after the request a delete may still start
     * @return what the ended removals came to, by the id of the reply
     */
    Map<UUID, ErasureReplyOutcome> remove(long workspaceId, List<Reply> replies, Duration limit);
}
