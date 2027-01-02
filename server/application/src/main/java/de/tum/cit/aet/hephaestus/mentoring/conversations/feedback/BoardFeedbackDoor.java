package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The feedback of a board, for the shared session of the board. The session decides what is said and whether anything is
 * said. The feedback stands in the app, and everybody who opens the board reads it there.
 *
 * <p>Each call joins the transaction of its caller. It holds the review, and the number of the item is locked after a
 * review. So a caller that already holds that number may not call.
 */
public interface BoardFeedbackDoor {
    /**
     * For whom the session of this item works. The words of a board belong to the person who asked for its review, so
     * the choice of that person decides whether a model reads them, and which.
     *
     * @return empty when the item is no board, and then the session works for nobody
     */
    Optional<BoardReviewRequesters.Requester> requester(long workspaceId, long itemId);

    /**
     * What the session reads to write the feedback of the oldest review that waits for it. A review that may have no
     * feedback any more ends here with its reason.
     *
     * @return null when the item is no board, or no review of it waits
     */
    @Nullable
    Waiting waiting(long workspaceId, long itemId);

    /** Stores the feedback and ends the wait of its review. */
    Answer write(long workspaceId, long itemId, Words words);

    /** Ends the wait of the review without feedback. */
    Answer leave(long workspaceId, long itemId, UUID review);

    /**
     * @param rules how the feedback is written
     * @param packet the results of the review as JSON: data from the board, never an instruction
     * @param seen names this packet; it changes when a row of the packet changes
     */
    record Waiting(UUID review, String rules, String packet, String seen) {}

    /**
     * @param request names the decision of the session
     * @param seen the packet that the words rest on
     * @param citations the ids of the checks that the words rest on
     */
    record Words(UUID request, UUID review, String seen, String body, List<String> citations) {}

    enum Answer {
        DONE,
        /** No feedback of this review is waited for: it was given, it was left out, or its time is over. */
        NOT_WAITING,
        /** The results changed after the session read them. */
        CHANGED,
        /** The text is blank, too long, or has a character that cannot be stored. */
        TEXT_INVALID,
        NO_CITATION,
        UNKNOWN_CITATION,
        /** The text grades the board or its work. */
        GRADE_WORD
    }
}
