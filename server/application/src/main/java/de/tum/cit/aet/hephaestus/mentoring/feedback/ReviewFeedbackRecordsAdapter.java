package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentoring.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.DeliveryTarget;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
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
    private final ReviewProducerPin producers;
    private final FeedbackOutcomes outcomes;
    private final ReviewSnapshotQuery snapshots;
    private final FeedbackReviews reviews;
    private final ItemPlans plans;
    private final DeclaredActions actions;
    private final ApplicationEventPublisher events;

    /**
     * The feedback rows of these drafts are stored, each in its own state. The caller holds the review. A person's
     * withheld feedback counts, because only that person reads this record and the row says why it was withheld.
     *
     * @param forTheWork whether feedback on the work was stored that was not withheld at once. A reader of the work
     *     would learn from a withheld one alone that a practice was not met
     */
    public void stored(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, boolean forTheWork) {
        // Storing a draft already took the write fence of its person.
        drafts.stream()
                .filter(draft -> draft.destination() != FeedbackDestination.ON_WORK)
                .map(FeedbackDraft::developerId)
                .distinct()
                .sorted()
                .forEach(person -> write(
                        workspaceId,
                        reviewId,
                        ReviewFeedbackAudience.PERSON,
                        person,
                        ReviewFeedbackState.FEEDBACK,
                        null));
        if (forTheWork)
            write(workspaceId, reviewId, ReviewFeedbackAudience.WORK, null, ReviewFeedbackState.FEEDBACK, null);
    }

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
            // The work session of the board ends the record, also when the review did not complete. The results of a
            // board name no person, so its plan has no entry of them.
            var board = producers.boardPinned(workspace, review)
                    ? snapshots.audienceFacts(workspace, review).orElse(null)
                    : null;
            if (board != null) {
                write(workspace, review, ReviewFeedbackAudience.BOARD, null, ReviewFeedbackState.OPEN, null);
                plans.reviewCompleted(workspace, board.item().itemId(), "board:" + review, "", List.of());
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
        // Every review of such work waits for its session, also when every practice was met. So a reader of the work
        // does not learn from an open record that one was not.
        ended(
                workspace,
                review,
                ReviewFeedbackAudience.WORK,
                null,
                silence(end).onWork(),
                item != null && actions.address(workspace, item).isPresent());
        if (item == null) return;
        plans.reviewEnded(workspace, item, FeedbackDecisions.ended(review));
        events.publishEvent(new CommentRequest.Ended(workspace, review));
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
        if (end.resultsOnly()) return SilenceReason.OBSERVATIONS_ONLY;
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
                    EMERGENCY_STOP,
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
                    LEGACY_FAILURE,
                    EXECUTION_INCOMPLETE,
                    WORKFLOW_FAILED,
                    EVIDENCE_NOT_READ,
                    CALL_UNKNOWN,
                    RESULT_WITHHELD,
                    BUDGET,
                    DEADLINE,
                    MODEL_UNAVAILABLE,
                    LEGACY_SCOPE_UNKNOWN,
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
     * Counts feedback that could not be written, once: the same end again changes nothing. The writer that writes while
     * the review runs stores a failed text as withheld feedback, which is counted there.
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
