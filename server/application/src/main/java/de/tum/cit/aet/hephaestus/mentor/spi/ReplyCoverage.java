package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Which Slack post answers each Slack source key (ADR 0123 decision 7): at most one post per key. A turn's commit covers
 * its sources, and restore rebuilds the rows from the posts' metadata alone. Each row belongs to the mentor request of
 * its source and goes with it, so an erasure of the request removes it.
 *
 * <p>A source key is {@code slack:<team>:<channel>:<ts>}. Every method runs in the caller's transaction, on the server
 * role, and takes a source's row lock in ascending source-key order.
 */
public interface ReplyCoverage {

    /** A covered source and the mentor request that it opened. */
    record Source(String sourceKey, long accountId, UUID requestId) {}

    sealed interface Cover permits Covered, AlreadyAnswered {}

    /** Every source now has a row with this key; a repeat with the same key is a retry and changes nothing. */
    record Covered() implements Cover {}

    /** At least one source is covered by another key. Nothing was written. Maps each such source key to that key. */
    record AlreadyAnswered(Map<String, String> otherKeys) implements Cover {}

    /** Covers {@code sources}, at most 10, with the effect that has {@code deliveryKey}. All or nothing; never throws for a conflict. */
    Cover cover(long workspaceId, String deliveryKey, List<Source> sources);

    /** Records the receipt's post {@code ts} on every row of {@code deliveryKey}. */
    void markPosted(long workspaceId, String deliveryKey, String postTs);

    /**
     * Deletes the source's row only while it carries {@code deliveryKey} and has no post {@code ts}.
     *
     * @return whether a row was deleted
     */
    boolean uncover(long workspaceId, String sourceKey, String deliveryKey);

    enum Recovery {
        /** The row was written with its post {@code ts}. */
        RESTORED,
        /** The row already carried this key; its post {@code ts} is now set. */
        ALREADY,
        /** Another key covers the source. Nothing was written; the caller may {@link #uncover} it first. */
        CONFLICT
    }

    /** Records a post found at restore for one source. */
    Recovery recoverPosted(long workspaceId, String deliveryKey, String postTs, Source source);
}
