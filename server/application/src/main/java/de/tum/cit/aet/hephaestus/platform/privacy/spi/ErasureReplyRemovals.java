package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Takes the Slack replies that a person's erasure froze out of Slack, and says what came of each one. */
public interface ErasureReplyRemovals {
    /**
     * Asks once for the removal of each reply, on the one action that its message has. A repeated call asks again only
     * when that action is gone, for example after a workspace purge. An answer that is still being sent ends first.
     *
     * <p>Joins the caller's transaction. The caller holds no lock on the account or the request, because this waits for
     * an attempt that is ending.
     *
     * @param locators the frozen replies that have no outcome yet
     * @param since a removal that failed before this time answers an earlier request
     * @param limit how long after the request a delete may still start
     * @return what the ended removals came to, by the locator of the reply
     */
    Map<String, ErasureReplyOutcome> remove(long workspaceId, List<String> locators, Instant since, Duration limit);

    /** Whether the removal of one of these replies has not ended. */
    boolean anyRunning(List<String> locators);
}
