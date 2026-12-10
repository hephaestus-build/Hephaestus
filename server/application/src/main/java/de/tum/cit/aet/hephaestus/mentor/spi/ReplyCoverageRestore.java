package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.List;
import java.util.Map;

/**
 * Rebuilds reply coverage from the Slack posts that a restore check found (MENTOR-RUNTIME-CONTRACT § Reply coverage in
 * the mentor runtime). It runs in the caller's transaction, which holds the checked action's row, on the server role. It
 * takes the keys in ascending source-key order and, per key, the source's request before its effect. It never locks
 * another outbox action.
 */
public interface ReplyCoverageRestore {

    /** One source key that a found post covers, with the post's delivery key and its Slack timestamp. */
    record Covered(String sourceKey, String deliveryKey, String postTs) {}

    enum Restored {
        /**
         * The coverage row now names the found post. An unsent answer with another key was withdrawn, and the request
         * ended {@code ALREADY_ANSWERED}.
         */
        RESTORED,
        /** Another key's post is in Slack or on its way, so both answers stand. Nothing was overwritten. */
        DUPLICATE,
        /** The source is erased or deleted. No coverage row comes back for it. */
        GONE
    }

    /**
     * Restores coverage for the keys of one person's DM. {@code accountId} is the person whose action the caller checks:
     * a DM's questions are theirs, and a key of anyone else's question is {@link Restored#GONE}.
     *
     * @return the outcome per source key
     */
    Map<String, Restored> restoreCoverage(long workspaceId, long accountId, List<Covered> covered);
}
