package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.List;

/** The READY conversation feedback of a developer that passes the delivery policy now. */
public interface PreparedConversationFeedback {
    /**
     * The newest pieces first. A piece is in it only when it passes the delivery policy at this read, with the check
     * that {@link ConversationClaims#claimConversationCopy} makes. A refused piece does not count toward the limit. The
     * read records no answer.
     */
    List<FeedbackHistoryEntry> readyForConversation(
            long workspaceId, long developerAccountId, Instant since, int limit);
}
