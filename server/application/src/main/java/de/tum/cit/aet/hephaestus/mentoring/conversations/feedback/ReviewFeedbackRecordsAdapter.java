package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ApprovedBoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.DeliveryTarget;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps one record of what Hephaestus said after a review, for each audience ({@link ReviewFeedback}). Every write runs
 * in the transaction of the fact that it records, so a record is never wrong for longer than that transaction.
 *
 * <p>Lock order: the review, then for each person by account their write fence and their record, then the record of the
 * work. Every writer keeps this order, also one that holds only the key of the review.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewFeedbackRecordsAdapter implements ReviewEnded, BoardFeedbackPort {
    private final ReviewFeedbackRepository records;
    private final Removals removals;
    private final ApprovedBoardReviews boards;
    private final FeedbackOutcomes outcomes;
    private final ReviewSnapshotQuery snapshots;
    private final FeedbackReviews reviews;
    private final ItemPlans plans;
    private final SessionComments comments;
    private final ApplicationEventPublisher events;

    @Override
    public void stopOpenFeedback(long workspaceId, UUID reviewId) {
        records.stopOpenFeedback(workspaceId, reviewId);
    }

    /**
     * Opens the record of each audience whose session still decides what is said, or records why the review ended
     * without feedback.
     */
    @Override
    public void reviewEnded(End end) {
        long workspace = end.workspaceId();
        UUID review = end.reviewId();
        if (end.forBoard()) {
            // The shared session of the board ends the record, also when the review did not complete. The results of a
            // board name no person, so its plan has no entry of them.
            var board = boards.isApproved(workspace, review)
                    ? snapshots.audienceFacts(workspace, review).orElse(null)
                    : null;
            if (board != null) {
                write(workspace, review, ReviewFeedbackAudience.BOARD, null, ReviewFeedbackState.OPEN, null);
                plans.reviewCompleted(workspace, board.item().itemId(), review, "board:" + review, "", List.of());
            } else
                write(
                        workspace,
                        review,
                        ReviewFeedbackAudience.BOARD,
                        null,
                        ReviewFeedbackState.SILENT,
                        silence(end).name());
            return;
        }
        // A review of earlier work gives nobody feedback, so no session decides about it.
        Long item = reviews.target(workspace, review)
                .filter(target -> target.origin() != ReviewOrigin.BACKFILL)
                .map(DeliveryTarget::itemId)
                .orElse(null);
        var open = item == null
                ? Set.<String>of()
                : plans.picture(workspace, item).entries().stream()
                        .filter(entry -> entry.key().place() == Place.PRIVATE
                                && (entry.state() == Entry.State.PLANNED || entry.state() == Entry.State.SAYING))
                        .map(entry -> entry.key().person())
                        .collect(Collectors.toSet());
        for (long person : end.people()) {
            if (!removals.holdForAccount(person, Removals.AccountWrite.CONTENT)) continue;
            ended(
                    workspace,
                    review,
                    ReviewFeedbackAudience.PERSON,
                    person,
                    end.notMet().contains(person) ? unwritten(end) : silence(end),
                    open.contains(People.person(person)));
        }
        // Every review of such work with results waits for its session, also when every practice was met. So a reader
        // of
        // the work does not learn from an open record that one was not. A cancelled review leaves nothing to decide.
        ended(
                workspace,
                review,
                ReviewFeedbackAudience.WORK,
                null,
                silence(end).onWork(),
                item != null && hasResults(end) && comments.handles(workspace, item));
        if (item == null) return;
        plans.reviewEnded(workspace, item, FeedbackDecisions.ended(review));
        events.publishEvent(new CommentRequest.Ended(workspace, review));
    }

    private static boolean hasResults(End end) {
        return end.completedAndSealed() || end.status() == ReviewStatus.COMPLETE;
    }

    /** @param waits whether a session still decides what this audience is told */
    private void ended(
            long workspace,
            UUID review,
            ReviewFeedbackAudience audience,
            @Nullable Long person,
            SilenceReason reason,
            boolean waits) {
        if (waits && reason == SilenceReason.NO_FEEDBACK)
            write(workspace, review, audience, person, ReviewFeedbackState.OPEN, null);
        else silent(workspace, review, audience, person, reason);
    }

    /** Why a person with a practice that was not met has no text from a producer that writes while the review runs. */
    private static SilenceReason unwritten(End end) {
        if (end.resultsOnly()) return SilenceReason.CHECKS_ONLY;
        if (end.stopReason() == ReviewStopReason.COMPOSITION_UNCONFIRMED) return SilenceReason.NOT_WRITTEN;
        if (end.status() == ReviewStatus.COMPLETE) return SilenceReason.NO_FEEDBACK;
        return silence(end);
    }

    /** There is no record, because there is no review. The plan of the work keeps the request and its answer. */
    @Override
    public void notStarted(long workspaceId, long itemId, ReviewRequest.CommentAnswer command, NotStarted reason) {
        events.publishEvent(new CommentRequest.NotReviewed(workspaceId, itemId, command, reason));
    }

    /**
     * Why a review that ended without a text, and without a producer that still writes, has none. A new stop reason does
     * not compile until this says whether the review failed.
     */
    private static SilenceReason silence(End end) {
        var fallback = end.completedAndSealed() && end.status() == ReviewStatus.PARTIAL
                ? SilenceReason.NO_FEEDBACK
                : SilenceReason.REVIEW_NOT_FINISHED;
        var stop = end.stopReason();
        if (stop == null) return end.status() == ReviewStatus.COMPLETE ? SilenceReason.NOTHING_TO_SAY : fallback;
        return switch (stop) {
            case REPLACED -> SilenceReason.NEWER_REVIEW;
            case SOURCES_MOVED -> SilenceReason.WORK_CHANGED;
            // A cancellation and a refusal also stand for causes that only a person may know.
            case ENGINE_CHANGED,
                    LINKED_WORK_NOT_ACCESSIBLE,
                    CANCELLED,
                    CANCELLED_BY_ADMIN,
                    RESTORE_HOLD,
                    READINESS_REFUSED -> SilenceReason.NO_FEEDBACK;
            // A setting, and the data of a person: neither is a failure, and nobody learns here which it was.
            case BOARD_REVIEWS_OFF, STALE_ROLLOUT_REVISION, PERSON_ATTRIBUTION_UNKNOWN, PERSON_DATA_ERASED ->
                SilenceReason.NO_FEEDBACK;
            // A lost writer leaves no record of whether a comment was due.
            case COMPOSITION_UNCONFIRMED -> SilenceReason.NO_FEEDBACK;
            case TIMED_OUT,
                    EXECUTION_FAILED,
                    PREPARATION_FAILED,
                    PROCESSING_FAILED,
                    EXECUTION_INCOMPLETE,
                    WORKFLOW_FAILED,
                    EVIDENCE_NOT_READ,
                    CALL_UNKNOWN,
                    CHECK_WITHHELD,
                    BUDGET,
                    DEADLINE,
                    MODEL_UNAVAILABLE,
                    CONTRACT_CHANGED,
                    NO_SANDBOX_ROOM,
                    PROVIDER_UNAVAILABLE,
                    EVIDENCE_TOO_LARGE,
                    NOT_RUN,
                    AUTHORITY_CHANGED,
                    PRACTICES_DISABLED -> fallback;
        };
    }

    /**
     * Counts feedback that could not be written, once: the same end again changes nothing.
     */
    private void count(
            FeedbackDestination destination,
            SilenceReason reason,
            ReviewFeedbackRepository.@Nullable Outcome recorded) {
        if (reason == SilenceReason.NOT_WRITTEN && recorded != null && recorded.getChanged())
            outcomes.notWritten(destination);
    }

    @Override
    public boolean wasWithheld(long workspaceId, UUID reviewId) {
        return records.boardWasWithheld(workspaceId, reviewId);
    }

    @Override
    public void delivered(long workspaceId, UUID reviewId) {
        endForBoard(workspaceId, reviewId, ReviewFeedbackState.FEEDBACK, null);
    }

    @Override
    public void withheld(long workspaceId, UUID reviewId, Enum<?> reason) {
        endForBoard(workspaceId, reviewId, ReviewFeedbackState.SILENT, reason.name());
    }

    private void endForBoard(long workspaceId, UUID reviewId, ReviewFeedbackState state, @Nullable String reason) {
        var recorded = write(workspaceId, reviewId, ReviewFeedbackAudience.BOARD, null, state, reason);
        if (recorded == null) throw new IllegalStateException("The review does not belong to this workspace.");
        if (!recorded.getState().equals(state.name()) || !Objects.equals(recorded.getReason(), reason))
            throw new IllegalStateException("The board feedback of this review already ended another way.");
    }

    /** Why the work, or one person, has no feedback. */
    private void silent(
            long workspaceId,
            UUID reviewId,
            ReviewFeedbackAudience audience,
            @Nullable Long accountId,
            SilenceReason reason) {
        boolean work = audience == ReviewFeedbackAudience.WORK;
        var shown = work ? reason.onWork() : reason;
        var recorded = write(workspaceId, reviewId, audience, accountId, ReviewFeedbackState.SILENT, shown.name());
        count(work ? FeedbackDestination.ON_WORK : FeedbackDestination.PRACTICE_PAGE, shown, recorded);
    }

    private ReviewFeedbackRepository.@Nullable Outcome write(
            long workspaceId,
            UUID reviewId,
            ReviewFeedbackAudience audience,
            @Nullable Long accountId,
            ReviewFeedbackState state,
            @Nullable String reason) {
        return records.write(workspaceId, reviewId, audience.name(), accountId, state.name(), reason, true);
    }
}
