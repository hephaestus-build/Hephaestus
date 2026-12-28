package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSeals;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The workspace must still have the board, and must still allow the call. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAuthority {
    private final ReviewSeals seals;
    private final ReviewedBoards boards;
    private final SharedWorkAiCheck sharedWorkAi;

    /**
     * Why a board's sealed event may open no request, or empty when it may. Whether the workspace lets AI read shared
     * work is left to the claim, which asks once the review has ended: a setting that is off only between the seal and
     * that end then loses nothing. MANDATORY.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> openRefusal(ReviewScope.Board board, SealedReviewRef review) {
        var gone = standing(board, review);
        if (gone.isPresent()) return gone;
        return seals.sealedFor(review, FeedbackProducer.BOARD) ? Optional.empty() : Optional.of(Reason.EVENT_MISMATCH);
    }

    /** Holds the board's row: why the board is not there to have the review, or empty when it is. */
    private Optional<Reason> standing(ReviewScope.Board board, SealedReviewRef review) {
        if (review.workspaceId() != board.workspaceId()) return Optional.of(Reason.EVENT_MISMATCH);
        return boards.hold(board.workspaceId(), board.boardId()) ? Optional.empty() : Optional.of(Reason.BOARD_GONE);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> refusal(ReviewScope scope, SealedReviewRef review) {
        if (!(scope instanceof ReviewScope.Board board)) return Optional.of(Reason.EVENT_MISMATCH);
        long workspace = board.workspaceId();
        var gone = standing(board, review);
        if (gone.isPresent()) return gone;
        switch (sharedWorkAi.boardUse(workspace, review.reviewId(), false)) {
            case BOARD_REVIEWS_OFF -> {
                return Optional.of(Reason.BOARD_REVIEWS_OFF);
            }
            case CONSENT_CHANGED -> {
                return Optional.of(Reason.AUTHOR_NOT_CONSENTING);
            }
            case AUTHORIZATION_CHANGED, WAIT -> {
                return Optional.of(Reason.UNAUTHORIZED);
            }
            case ALLOWED -> {}
        }
        if (!seals.sealedFor(review, FeedbackProducer.BOARD)) return Optional.of(Reason.EVENT_MISMATCH);
        return Optional.empty();
    }
}
