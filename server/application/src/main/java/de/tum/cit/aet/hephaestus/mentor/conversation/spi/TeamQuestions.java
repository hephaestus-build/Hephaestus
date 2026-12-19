package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What the answer to a member's question in a team review's discussion may read (ADR 0165, ADR 0167): the question,
 * the messages before it, and which of the review's results every current member of the team reads. Each method runs
 * in the caller's transaction and locks nothing.
 */
public interface TeamQuestions {
    /**
     * The question, while it still has its words and its author. Empty once the asker took it back or an erasure emptied
     * it, and for a message that is not a member's message of the team.
     */
    Optional<Question> find(long workspaceId, UUID teamId, UUID messageId);

    /**
     * Up to {@code limit} messages of the thread before {@code seq}, newest first, that every current member still
     * reads: each member's message that has its words, and each message of Hephaestus that has its text.
     */
    List<Earlier> before(long workspaceId, UUID teamId, UUID threadId, long seq, int limit);

    /**
     * The results among {@code resultIds} that every current member of the team may read, as the review's page shows
     * them. The caller passes results of the review only. Empty when the team has no current member, or when one of
     * them may not read the review.
     */
    Set<UUID> readableByTheTeam(long workspaceId, UUID teamId, UUID reviewId, Collection<UUID> resultIds);

    /** A member's question. Its words are untrusted, and {@link #toString} leaves them out. */
    record Question(
            UUID reviewId, UUID threadId, UUID messageId, long seq, long askerId, String text, Instant askedAt) {
        @Override
        public String toString() {
            return "TeamQuestions.Question[messageId=" + messageId + ", seq=" + seq + "]";
        }
    }

    /**
     * A message before the question. It names no author: the answer must not name a member.
     *
     * @param byMember whether a member wrote it, or Hephaestus
     */
    record Earlier(UUID messageId, long seq, boolean byMember, String text, Instant writtenAt) {
        @Override
        public String toString() {
            return "TeamQuestions.Earlier[messageId=" + messageId + ", seq=" + seq + "]";
        }
    }
}
