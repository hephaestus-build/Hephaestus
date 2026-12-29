package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope.StoredOwnerOperation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hands a sealed board review to the board writer if the workspace allows it. */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
@StoredOwnerOperation
public class BoardReviewSeal {

    /** What a seal holds for a board before it holds the submitted version. */
    public sealed interface BoardHold {
        /** The seal needs no board: the review is pinned, it is no item review, or its work is no board. */
        BoardHold NONE = new None();

        record None() implements BoardHold {}

        /** A board review that gets only its results. */
        record Refused(FeedbackProducerReason reason) implements BoardHold {}

        /** The board, share-locked until the seal commits. */
        record Locked(long boardId) implements BoardHold {}
    }

    private final ReviewProducerPin pins;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;
    private final ReviewSnapshotQuery reviews;
    private final WorkspaceLocks workspaceLocks;
    private final Boards boards;
    private final SealedBoardReviewHandoff handoff;
    private final BoardFeedbackPort boardFeedback;
    private final SharedWorkAiPermission sharedWorkAi;

    /**
     * The first step of a seal after its copy fence, before the submitted version, the review and the job. The review
     * and its origin are read with no lock: each is set once, when the review is written, and a pin, once set, never
     * changes. The workspace's rule for shared work is read under the workspace's share lock, so a change of it waits
     * for the seal.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BoardHold holdBoard(long workspaceId, UUID reviewId) {
        // A projection, never the entity: the seal's first load of the review must be the one under its lock.
        var review = reviews.audienceFacts(workspaceId, reviewId).orElse(null);
        if (review == null
                || review.kind() != ReviewKind.ITEM
                || !review.item().kind().isCapturedWork()) return BoardHold.NONE;
        var boardId = review.item().sourceId();
        if (boardId != null) owners.ofBoardJob(workspaceId, boardId);
        if (resolved(workspaceId, reviewId)) return BoardHold.NONE;
        if (!workspaceLocks.holdActive(workspaceId))
            return new BoardHold.Refused(FeedbackProducerReason.WORKSPACE_INACTIVE);
        if (review.origin() != ReviewOrigin.REQUEST) return new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED);
        if (!sharedWorkAi.permitsSharedWork(workspaceId))
            return new BoardHold.Refused(FeedbackProducerReason.BOARD_REVIEWS_OFF);
        return boardId != null && boards.hold(workspaceId, boardId)
                ? new BoardHold.Locked(boardId)
                : new BoardHold.Refused(FeedbackProducerReason.NO_CURRENT_BOARD);
    }

    /**
     * The seal holds the review and the board decision from {@link #holdBoard}. The pin and the inbox event commit
     * together.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean accept(ReviewJob job, String admissionDigest, BoardHold board) {
        long workspace = job.getWorkspaceId();
        UUID review = job.getReviewId();
        if (board instanceof BoardHold.None || resolved(workspace, review)) return false;
        if (board instanceof BoardHold.Refused refused) {
            boardFeedback.withheld(workspace, review, refused.reason());
            return false;
        }
        var locked = (BoardHold.Locked) board;
        var outcome = handoff.admitBoard(new SealedBoardReviewHandoff.SealedBoardReview(
                workspace, review, job.getId(), locked.boardId(), admissionDigest, Instant.now()));
        if (outcome instanceof SealedBoardReviewHandoff.BoardAdmission.Admitted) {
            pins.pinBoard(workspace, review);
            return true;
        }
        boardFeedback.withheld(workspace, review, FeedbackProducerReason.EVENT_MISMATCH);
        return false;
    }

    private boolean resolved(long workspace, UUID review) {
        return pins.hasPin(workspace, review) || boardFeedback.wasWithheld(workspace, review);
    }

    /** Publishes the event once the board's job and its admission are saved. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void handOff(ReviewJob job) {
        events.publishEvent(new ReviewSealed(job.getReviewId(), job.getWorkspaceId(), job.getId()));
    }
}
