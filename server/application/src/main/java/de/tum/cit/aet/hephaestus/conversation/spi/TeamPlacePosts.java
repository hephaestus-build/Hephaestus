package de.tum.cit.aet.hephaestus.conversation.spi;

import java.util.UUID;

/**
 * Writes Hephaestus's messages into the review discussions of project teams (ADR 0165). Every method requires the
 * caller's transaction, and what it writes commits or rolls back with it.
 *
 * <p>Before {@link #post} or {@link #tryPost} the caller holds the workspace row {@code FOR SHARE}, taken before any
 * other lock of its transaction. A workspace purge holds that row for update, so a post and a purge wait for each other
 * while one of them holds nothing the other needs. This port does not take the lock.
 */
public interface TeamPlacePosts {
    /**
     * The discussion of a team review, created if the review has none. A removed team gets one too. The database refuses
     * a review that is not for this team of this workspace.
     */
    UUID open(long workspaceId, UUID teamId, UUID reviewId);

    /**
     * Writes one message into the discussion of a team review. One request writes at most one message, and a discussion
     * holds at most one {@code REVIEW_FEEDBACK}: a repeat is answered with the stored message.
     *
     * <p>Lock order: before this call the caller takes the locks of its own rules, among them the reviews behind the
     * sources and every {@code REVIEW} and {@code MESSAGE} source. This call locks the team {@code FOR SHARE}, then
     * the team's versions and results among the sources, and the thread last. Lock no other row after it. Requires
     * {@code READ COMMITTED}.
     *
     * @throws IllegalStateException for a composed message of a team that is removed or unknown
     */
    TeamPostResult post(TeamPost post);

    /**
     * As {@link #post} for a message that was not composed, but it skips a held row, and it waits at most 200 ms at
     * each lock that it cannot skip. After {@link TeamPostResult.Busy} the caller rolls its transaction back, which can
     * be unusable, and tries again later.
     *
     * @throws IllegalArgumentException for a composed message
     */
    TeamPostResult tryPost(TeamPost post);
}
