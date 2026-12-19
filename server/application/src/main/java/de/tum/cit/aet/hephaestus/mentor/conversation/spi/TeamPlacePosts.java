package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.io.Serial;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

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
     * sources and every {@code REVIEW} source, and no {@code MESSAGE} source. This call locks the team
     * {@code FOR SHARE}, then the team's versions and results among the sources, and the thread. With a {@code MESSAGE}
     * source it then takes the team redaction lock in shared mode, before the database locks that message. Lock no
     * other row after the call, and after a call with a {@code MESSAGE} source neither redact team text nor wait for the
     * person-data copy fence in the same transaction. Requires {@code READ COMMITTED}.
     *
     * <p>A post with a {@code MESSAGE} source waits while team text is removed. Past the pool's lock bound it fails with
     * {@link org.springframework.dao.CannotAcquireLockException}, and the caller repeats its transaction.
     *
     * @throws IllegalStateException for a composed message of a team that is removed or unknown
     * @throws SourceNotStanding when a source no longer names a standing target of the post's team
     */
    TeamPostResult post(TeamPost post);

    /**
     * As {@link #post} for a message that was not composed, but it skips a held row, and it waits at most 200 ms at
     * each lock that it cannot skip. After {@link TeamPostResult.Busy} the caller rolls its transaction back, which can
     * be unusable, and tries again later.
     *
     * @throws IllegalArgumentException for a composed message
     * @throws SourceNotStanding as {@link #post}
     */
    TeamPostResult tryPost(TeamPost post);

    /**
     * A source of the post no longer names a standing target of its team: the target went, lost its content or left the
     * team. The writer finds it before the message, or the database refuses it at the source's insert when a change
     * commits in between. Nothing of the post stays, and the caller's transaction must roll back.
     */
    final class SourceNotStanding extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public SourceNotStanding(String detail, @Nullable Throwable cause) {
            super(detail, cause);
        }
    }
}
