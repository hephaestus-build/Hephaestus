package de.tum.cit.aet.hephaestus.mentor.review.board;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.runtime.BoardAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorBoardAttempts;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import tools.jackson.databind.ObjectMapper;

/** What the model call of a board review sends beside its fixed instructions, for a test with stored rows. */
public final class BoardReadPayload {
    private BoardReadPayload() {}

    /** Requires a transaction. */
    public static String of(
            MentorBoardAttempts attempts,
            SealedReviewReads reads,
            FeedbackModeQuery modes,
            StoppedPractices stopped,
            BoardAttemptLease lease) {
        var read = new BoardFeedbackRead(attempts, reads, modes, stopped, new ObjectMapper()).read(lease);
        assertThat(read).isInstanceOf(BoardFeedbackRead.Packet.class);
        return ((BoardFeedbackRead.Packet) read).ready().payload();
    }
}
