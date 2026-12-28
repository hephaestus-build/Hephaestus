package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import java.io.Serial;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records how a board review ended without the mentor's feedback (ADR 0165): the board feedback withheld with its code,
 * in the caller's transaction. The code is for operators: the board shows only the review's results.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardReviewEndings {
    private final ReviewedBoards boards;
    private final BoardFeedbackPort feedback;
    private final ExhaustedClaims exhausted;

    /** {@link ExhaustedClaims#reason}, for a board's review. */
    MentorRequest.EndReason reason(
            MentorRequest.EndReason rule, long workspace, @Nullable UUID attempt, @Nullable Long epoch) {
        return exhausted.reason(rule, workspace, attempt, epoch);
    }

    /**
     * For a path that skips held rows. The caller holds the review's key lock and the request.
     *
     * @throws Busy while another transaction holds the board; the caller's transaction must roll back
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withheldWithoutWaiting(ReviewScope.Board board, UUID review, Enum<?> reason) {
        if (!boards.tryHold(board.workspaceId(), board.boardId())) throw new Busy();
        feedback.withheld(board.workspaceId(), review, reason);
    }

    /** As {@link #withheldWithoutWaiting}, for a path that waits, such as a prepare or a commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withheld(ReviewScope.Board board, UUID review, Enum<?> reason) {
        if (!boards.hold(board.workspaceId(), board.boardId()))
            throw new IllegalStateException("The board of review " + review + " is unknown");
        feedback.withheld(board.workspaceId(), review, reason);
    }

    /** Another transaction holds a row that the ending needs. The next pass ends the review again. */
    static final class Busy extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Busy() {
            super("A board review's ending waits for a row that another transaction holds", null, false, false);
        }
    }
}
