package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A review of a person's work uses the review's own writer. Backfills, files, repositories, documents and chat threads
 * keep observations only.
 *
 * <p>The mentor writes the one feedback of a requested board review, in a workspace whose rule permits shared work to
 * reach a model (ADR 0165). It reads no member's AI choice. A board review that gets only its results records why, once.
 */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class FeedbackProducerSelection {
    private static final Set<ItemKind> FEEDBACK_KINDS = Set.of(
            new ItemKind("scm.pull_request"), new ItemKind("scm.pull_request_review"), new ItemKind("scm.issue"));

    public record Choice(FeedbackProducer producer, FeedbackProducerReason reason) {}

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
        if (pins.pinned(workspaceId, reviewId).isPresent()) return BoardHold.NONE;
        // A projection, never the entity: the seal's first load of the review must be the one under its lock.
        var review = reviews.audienceFacts(workspaceId, reviewId).orElse(null);
        if (review == null
                || review.kind() != ReviewKind.ITEM
                || !review.item().kind().isCapturedWork()) return BoardHold.NONE;
        if (!workspaceLocks.holdActive(workspaceId))
            return new BoardHold.Refused(FeedbackProducerReason.WORKSPACE_INACTIVE);
        if (review.origin() != ReviewOrigin.REQUEST) return new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED);
        if (!sharedWorkAi.permitsSharedWork(workspaceId))
            return new BoardHold.Refused(FeedbackProducerReason.BOARD_REVIEWS_OFF);
        var boardId = review.item().sourceId();
        return boardId != null && boards.hold(workspaceId, boardId)
                ? new BoardHold.Locked(boardId)
                : new BoardHold.Refused(FeedbackProducerReason.NO_CURRENT_BOARD);
    }

    /**
     * In the seal's transaction, which holds the review's write lock, has the admission's digest and took {@code board}
     * from {@link #holdBoard} first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Choice choose(ReviewJob job, ReviewSnapshot review, String admissionDigest, BoardHold board) {
        var pinned = pins.pinned(job.getWorkspaceId(), job.getReviewId());
        if (pinned.isPresent()) return chosen(job, new Choice(pinned.get(), FeedbackProducerReason.INHERITED));
        var choice = route(job, review, admissionDigest, board);
        pins.pin(job.getWorkspaceId(), job.getReviewId(), choice.producer());
        // The record's database rule reads the pin, so it follows it. The mentor records the end of a BOARD review.
        if (choice.producer() == FeedbackProducer.OBSERVATIONS && !(board instanceof BoardHold.None))
            boardFeedback.withheld(job.getWorkspaceId(), job.getReviewId(), choice.reason());
        return chosen(job, choice);
    }

    /**
     * The producer of a seal that stores nothing because its submitted version ended: the review's pin, or {@code
     * OBSERVATIONS}, which composes no feedback. It records nothing for the board: the version is gone.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Choice observationsOnly(ReviewJob job, BoardHold board) {
        var pinned = pins.pinned(job.getWorkspaceId(), job.getReviewId());
        if (pinned.isPresent()) return chosen(job, new Choice(pinned.get(), FeedbackProducerReason.INHERITED));
        pins.pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        return chosen(
                job,
                new Choice(
                        FeedbackProducer.OBSERVATIONS,
                        switch (board) {
                            case BoardHold.Refused refused -> refused.reason();
                            case BoardHold.Locked _ -> FeedbackProducerReason.NO_CURRENT_BOARD;
                            case BoardHold.None _ -> FeedbackProducerReason.WORKSPACE_INACTIVE;
                        }));
    }

    /**
     * Announces the choice, so a listener counts and logs it once the seal that made it commits: a seal that rolls back
     * chose nothing. Each seal announces once, also a later seal of a pinned review, which takes the pin with the reason
     * {@code inherited}.
     */
    private Choice chosen(ReviewJob job, Choice choice) {
        events.publishEvent(new ReviewProducerChosen(
                job.getId(), job.getReviewId(), job.getWorkspaceId(), choice.producer(), choice.reason()));
        return choice;
    }

    /** Hands the sealed review to its producer's listeners, once the seal kept its inputs and saved the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void handOff(ReviewJob job) {
        events.publishEvent(new ReviewSealed(job.getReviewId(), job.getWorkspaceId(), job.getId()));
    }

    /**
     * Work that takes no feedback gets only its observations, before any other rule (ADR 0160, amendment of
     * 2026-12-14). A backfill never delivers, whatever its work is, so its reason comes first. A file or a repository is
     * reviewed only as operational work, and a chat thread or a document has no feedback route (ADR 0160, route
     * table). A scan never comes here: its seal sets {@code SCAN} on its job.
     */
    private Choice route(ReviewJob job, ReviewSnapshot review, String admissionDigest, BoardHold board) {
        if (review.item().kind().isCapturedWork()) return routeBoard(job, admissionDigest, board);
        if (review.origin() == ReviewOrigin.BACKFILL) return observations(FeedbackProducerReason.BACKFILL);
        return FEEDBACK_KINDS.contains(review.item().kind())
                ? new Choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED)
                : observations(FeedbackProducerReason.NO_FEEDBACK_ROUTE);
    }

    private Choice routeBoard(ReviewJob job, String admissionDigest, BoardHold board) {
        return switch (board) {
            case BoardHold.None _ -> observations(FeedbackProducerReason.WORKSPACE_INACTIVE);
            case BoardHold.Refused refused -> observations(refused.reason());
            case BoardHold.Locked locked -> {
                var outcome = handoff.admitBoard(new SealedBoardReviewHandoff.SealedBoardReview(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getId(),
                        locked.boardId(),
                        admissionDigest,
                        Instant.now()));
                yield outcome instanceof SealedBoardReviewHandoff.BoardAdmission.Admitted
                        ? new Choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND)
                        : observations(FeedbackProducerReason.EVENT_MISMATCH);
            }
        };
    }

    private static Choice observations(FeedbackProducerReason reason) {
        return new Choice(FeedbackProducer.OBSERVATIONS, reason);
    }
}
