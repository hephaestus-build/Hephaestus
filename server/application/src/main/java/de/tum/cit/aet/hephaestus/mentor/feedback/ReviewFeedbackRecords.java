package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
public class ReviewFeedbackRecords implements ReviewEnded, ReviewSilences, TeamFeedbackPort {
    private final ReviewFeedbackRepository records;
    private final Removals removals;
    private final ReviewProducerPin producers;
    private final FeedbackOutcomes outcomes;
    private final CommandAnswers answers;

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

    /** Adds the records that are missing: open where the mentor still writes, and otherwise the reason. */
    @Override
    public void reviewEnded(End end) {
        long workspace = end.workspaceId();
        UUID review = end.reviewId();
        // Also when every record is there already: feedback that was withheld during the review waits for its end.
        answers.decidedOnWork(workspace, review);
        // None when the review never sealed.
        @Nullable
        FeedbackProducer producer = producers.pinned(workspace, review).orElse(null);
        // A team can also read the review of a person's work. Its producer then writes on the work and to the person.
        if (end.forTeam()
                && (producer == null
                        || producer == FeedbackProducer.TEAM
                        || producer == FeedbackProducer.OBSERVATIONS)) {
            // The team's mentor ends its own record, also when the review did not complete.
            if (producer == FeedbackProducer.TEAM)
                write(workspace, review, ReviewFeedbackAudience.TEAM, null, ReviewFeedbackState.OPEN, null);
            else toTeam(workspace, review, silence(end, producer));
            return;
        }
        boolean completed = end.status() == ReviewStatus.COMPLETE || end.status() == ReviewStatus.PARTIAL;
        // A person's mentor writes nothing on an issue or on somebody's review, so a failure there is private.
        boolean personOnly = completed
                && producer == FeedbackProducer.MENTOR
                && end.itemKind() != null
                && !FeedbackProducerSelection.PULL_REQUEST.equals(end.itemKind());
        boolean writesOnWork = completed
                && !personOnly
                && (producer == FeedbackProducer.MENTOR || producer == FeedbackProducer.WORK_PLACE);
        boolean unavailable = false;
        for (long person : end.people()) {
            // An erased person, or an account that is gone, gets no record and does not stop the end of the review.
            if (!removals.holdForAccount(person, Removals.AccountWrite.CONTENT)) {
                unavailable = true;
                continue;
            }
            if (completed && producer == FeedbackProducer.MENTOR)
                write(workspace, review, ReviewFeedbackAudience.PERSON, person, ReviewFeedbackState.OPEN, null);
            else
                silent(
                        workspace,
                        review,
                        ReviewFeedbackAudience.PERSON,
                        person,
                        completed && producer == FeedbackProducer.WORK_PLACE
                                ? SilenceReason.WORK_ONLY
                                : end.notMet().contains(person) ? unwritten(end, producer) : silence(end, producer));
        }
        // An erasure can take the request of the one person that this review's mentor writes for. Nothing else would
        // then end the record of the work.
        if (writesOnWork && !(producer == FeedbackProducer.MENTOR && unavailable))
            write(workspace, review, ReviewFeedbackAudience.WORK, null, ReviewFeedbackState.OPEN, null);
        else
            silent(
                    workspace,
                    review,
                    ReviewFeedbackAudience.WORK,
                    null,
                    personOnly
                            ? SilenceReason.PERSON_ONLY
                            : writesOnWork ? SilenceReason.NO_FEEDBACK : silence(end, producer));
    }

    /** Why a person with a practice that was not met has no text from a producer that writes while the review runs. */
    private static SilenceReason unwritten(End end, @Nullable FeedbackProducer producer) {
        // The review ended before the writer confirmed anything, and a text for this person was due.
        if (end.stopReason() == ReviewStopReason.COMPOSITION_UNCONFIRMED) return SilenceReason.NOT_WRITTEN;
        // The writer finished, and a text that failed ends its review partial. So this is neither a failure nor a
        // review with nothing to say.
        if (end.status() == ReviewStatus.COMPLETE && producer == FeedbackProducer.LEGACY)
            return SilenceReason.NO_FEEDBACK;
        return silence(end, producer);
    }

    /** The answer is a queued reply. There is no record, because there is no review. */
    @Override
    public void notStarted(long workspaceId, long itemId, ReviewRequest.CommentAnswer command, NotStarted reason) {
        answers.notStarted(workspaceId, itemId, command, reason);
    }

    /**
     * Why a review that ended without a text, and without a producer that still writes, has none. A new stop reason does
     * not compile until this says whether the review failed.
     */
    private static SilenceReason silence(End end, @Nullable FeedbackProducer producer) {
        if (producer == FeedbackProducer.OBSERVATIONS) return SilenceReason.OBSERVATIONS_ONLY;
        var stop = end.stopReason();
        if (stop == null)
            return end.status() == ReviewStatus.COMPLETE
                    ? SilenceReason.NOTHING_TO_SAY
                    : SilenceReason.REVIEW_NOT_FINISHED;
        return switch (stop) {
            case REPLACED -> SilenceReason.NEWER_REVIEW;
            case SOURCES_MOVED -> SilenceReason.WORK_CHANGED;
            // A cancellation and a refusal also stand for causes that only a person may know.
            case CANCELLED, CANCELLED_BY_ADMIN, READINESS_REFUSED -> SilenceReason.NO_FEEDBACK;
            // A setting, and the data of a person: neither is a failure, and nobody learns here which it was.
            case TEAM_AI_NOT_PERMITTED, STALE_ROLLOUT_REVISION, PERSON_ATTRIBUTION_UNKNOWN, PERSON_DATA_ERASED ->
                SilenceReason.NO_FEEDBACK;
            // A lost writer leaves no record of whether a comment was due.
            case COMPOSITION_UNCONFIRMED -> SilenceReason.NO_FEEDBACK;
            case TIMED_OUT,
                    EXECUTION_FAILED,
                    PREPARATION_FAILED,
                    PROCESSING_FAILED,
                    LEGACY_FAILURE,
                    EXECUTION_INCOMPLETE,
                    ANSWER_CONFLICT,
                    ANSWER_MISSING,
                    ANSWER_INVALID,
                    RESULT_WITHHELD,
                    SUSPECT_LISTING,
                    BUDGET,
                    USAGE_UNVERIFIABLE,
                    DEADLINE,
                    ENUMERATION_FAILED,
                    ENUMERATION_LIMIT,
                    NO_SCAN_PRACTICES,
                    MODEL_CHANGED,
                    MODEL_UNAVAILABLE,
                    ERROR,
                    LEGACY_SCOPE_UNKNOWN,
                    CONTRACT_CHANGED,
                    NO_SANDBOX_ROOM,
                    PROVIDER_UNAVAILABLE,
                    EVIDENCE_TOO_LARGE,
                    NOT_RUN,
                    AUTHORITY_CHANGED,
                    PRACTICES_DISABLED -> SilenceReason.REVIEW_NOT_FINISHED;
        };
    }

    @Override
    public void onWork(long workspaceId, UUID reviewId, SilenceReason reason) {
        silent(workspaceId, reviewId, ReviewFeedbackAudience.WORK, null, reason);
        answers.decidedOnWork(workspaceId, reviewId);
    }

    @Override
    public void toPerson(long workspaceId, UUID reviewId, long accountId, SilenceReason reason) {
        // An account that may get no new row can still have an open record, which ends here.
        var recorded = records.write(
                workspaceId,
                reviewId,
                ReviewFeedbackAudience.PERSON.name(),
                accountId,
                ReviewFeedbackState.SILENT.name(),
                reason.name(),
                removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT));
        count(FeedbackDestination.PRACTICE_PAGE, reason, recorded);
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
    public void toTeam(long workspaceId, UUID reviewId, Enum<?> reason) {
        write(workspaceId, reviewId, ReviewFeedbackAudience.TEAM, null, ReviewFeedbackState.SILENT, reason.name());
    }

    @Override
    public void delivered(long workspaceId, UUID reviewId) {
        endForTeam(workspaceId, reviewId, ReviewFeedbackState.FEEDBACK, null);
    }

    @Override
    public void withheld(long workspaceId, UUID reviewId, Enum<?> reason) {
        endForTeam(workspaceId, reviewId, ReviewFeedbackState.SILENT, reason.name());
    }

    private void endForTeam(long workspaceId, UUID reviewId, ReviewFeedbackState state, @Nullable String reason) {
        var recorded = write(workspaceId, reviewId, ReviewFeedbackAudience.TEAM, null, state, reason);
        if (recorded == null) throw new IllegalStateException("The review does not belong to this workspace.");
        if (!recorded.getState().equals(state.name()) || !Objects.equals(recorded.getReason(), reason))
            throw new IllegalStateException("The team feedback of this review already ended another way.");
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
