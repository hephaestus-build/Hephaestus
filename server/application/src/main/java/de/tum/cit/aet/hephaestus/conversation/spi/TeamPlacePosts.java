package de.tum.cit.aet.hephaestus.conversation.spi;

import java.util.UUID;

/**
 * Writes Hephaestus's messages into the review discussions of project teams (ADR 0165). Every method requires the
 * caller's transaction, and what it writes commits or rolls back with it.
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
     * <p>Lock order: before this call the caller locks the team, then its own rows, among them the review behind every
     * {@code MESSAGE} source. This call locks the team {@code FOR SHARE}, then the versions and the results among the
     * sources, and the thread last. Lock no other row after it. Requires {@code READ COMMITTED}.
     *
     * @throws IllegalStateException for a composed message of a team that is removed or unknown
     */
    TeamPostResult post(TeamPost post);

    /**
     * As {@link #post} for a message that was not composed, but it does not wait for another transaction. After {@link
     * TeamPostResult.Busy} the caller rolls its transaction back, which can be unusable, and tries again later.
     *
     * @throws IllegalArgumentException for a composed message
     */
    TeamPostResult tryPost(TeamPost post);
}
