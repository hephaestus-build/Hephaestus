package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Whether feedback may be shown or sent. The order of the refusals is behavior: the first one is the reason that is
 * stored and read. {@link FeedbackGate} collects the facts.
 */
final class MaySpeak {
    private MaySpeak() {}

    /**
     * @param review null when the review is gone
     * @param policyFound whether the workspace has a policy for the developer
     * @param deliveryEnabled false on the work when comments on the work are off, and for a removed person
     * @param sharedOffSinceReview whether shared conversations were turned off after the review started. Only for feedback on
     *     the work
     * @param sharedOff whether they are off now. Only for feedback on the work
     * @param work null for feedback that names no work or that only its developer sees
     */
    record Facts(
            FeedbackDestination destination,
            @Nullable Review review,
            boolean policyFound,
            boolean sharedOffSinceReview,
            boolean inScope,
            boolean deliveryEnabled,
            boolean markedIncorrect,
            Basis basis,
            @Nullable Work work,
            boolean evidencePermitted,
            boolean sharedOff) {}

    /** @param answer whether work for the developer may go on */
    record Review(ReviewStatus status, ReviewOrigin origin, ServingAnswer answer) {}

    /** What the results that the feedback rests on say together about the work and the practices. */
    record Basis(boolean stale, boolean workChanged, boolean practiceChanged, boolean unverifiable) {
        boolean current() {
            return !stale && !unverifiable;
        }
    }

    /** The work that feedback on the work names, as it is now. */
    sealed interface Work {
        record Read(Map<String, String> state) implements Work {}

        record Unavailable(FeedbackStopReason reason) implements Work {}
    }

    /** A fact that can cost a read. {@link #refusal} asks for it only when no earlier refusal holds. */
    enum LateFact {
        /** The workspace lets no feedback through, whoever it is for. */
        WORKSPACE_OFF,
        PERSON_REMOVED,
        /** An admin stopped a practice, or did so after the review of feedback that its person did not get yet. */
        PRACTICE_STOPPED,
        PRACTICE_OFF,
        /** The mode of a practice does not allow the destination unasked. */
        PRACTICE_ON_REQUEST,
        /** A practice does not allow the destination, although its mode does. */
        WORK_COPY_OFF,
        /** The tool refuses this server's access to the work for now. */
        WORK_REFUSED_FOR_NOW,
        /** A practice version does not accept the state of the work. */
        WORK_STATE_NOT_ACCEPTED,
        RESTORE_HOLD
    }

    /** Why the feedback may not be shown or sent, or null when it may. */
    static @Nullable FeedbackStopReason refusal(Facts facts, Predicate<LateFact> holds) {
        var review = facts.review();
        if (review == null || review.status() == ReviewStatus.CANCELLED) return FeedbackStopReason.REVIEW_CANCELLED;
        if (review.origin() == ReviewOrigin.BACKFILL) return FeedbackStopReason.BACKFILL_QUIET;
        // Before every reason about the person, so that a workspace that delivers nothing gives one reason for
        // everybody.
        if (!facts.policyFound()
                || (!(review.answer() instanceof ServingAnswer.Go) && holds.test(LateFact.WORKSPACE_OFF)))
            return FeedbackStopReason.WORKSPACE_DISABLED;
        if (facts.sharedOffSinceReview()) return FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        if (!facts.inScope()) return FeedbackStopReason.OUTSIDE_CURRENT_SCOPE;
        if (holds.test(LateFact.PERSON_REMOVED)) return FeedbackStopReason.PERSON_SUPPRESSED;
        var refused = answerRefusal(review.answer(), facts.destination());
        if (refused != null) return refused;
        if (!facts.deliveryEnabled()) return FeedbackStopReason.DELIVERY_OFF;
        // Before the mode, which a stopped practice keeps: its resume opens the same places again.
        if (holds.test(LateFact.PRACTICE_STOPPED)) return FeedbackStopReason.PRACTICE_STOPPED;
        if (holds.test(LateFact.PRACTICE_OFF)) return FeedbackStopReason.FEEDBACK_OFF;
        if (holds.test(LateFact.PRACTICE_ON_REQUEST)) return FeedbackStopReason.FEEDBACK_ON_REQUEST;
        // A turned-off work copy is its own reason, so it is never read as missing evidence or as On request.
        if (holds.test(LateFact.WORK_COPY_OFF)) return FeedbackStopReason.WORK_COPY_OFF;
        if (facts.markedIncorrect()) return FeedbackStopReason.CHECK_MARKED_INCORRECT;
        // Work that cannot be read cannot prove its sources either: say why, never that it changed or lacks evidence.
        if (facts.work() instanceof Work.Unavailable(FeedbackStopReason reason)) return reason;
        var basis = facts.basis();
        if (basis.stale()) return FeedbackStopReason.versionChange(basis.workChanged(), basis.practiceChanged());
        if (basis.unverifiable())
            return holds.test(LateFact.WORK_REFUSED_FOR_NOW)
                    ? FeedbackStopReason.ITEM_NOT_VISIBLE
                    : FeedbackStopReason.UNCORROBORATED;
        if (facts.work() instanceof Work.Read(Map<String, String> state)) {
            var closed = stateRefusal(state, holds);
            if (closed != null) return closed;
        }
        if (!facts.evidencePermitted()) return FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
        if (facts.sharedOff()) return FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        if (facts.destination() == FeedbackDestination.ON_WORK && holds.test(LateFact.RESTORE_HOLD))
            return FeedbackStopReason.INSTANCE_SILENCED;
        return null;
    }

    /**
     * What stops the feedback for its developer, or null when it may go on. Feedback that only its developer sees stays
     * with them until they choose No AI: it needs no choice, because no model reads it again.
     */
    static @Nullable FeedbackStopReason answerRefusal(ServingAnswer answer, FeedbackDestination destination) {
        return switch (answer) {
            case ServingAnswer.Go _ -> null;
            case ServingAnswer.Wait(var reason) ->
                switch (reason) {
                    case PAUSED, CLOSING -> FeedbackStopReason.WORKSPACE_DISABLED;
                    // Only a held question answers this, and its caller asks again.
                    case BUSY -> null;
                };
            case ServingAnswer.Ended(var reason) ->
                switch (reason) {
                    case WORKSPACE_GONE, SWITCHED_OFF -> FeedbackStopReason.WORKSPACE_DISABLED;
                    case PERSON_GONE, NOT_ACTIVE -> FeedbackStopReason.RECIPIENT_UNAVAILABLE;
                    case UNATTRIBUTED, NOT_A_MEMBER, LEFT_SINCE, NOT_REVIEWED ->
                        FeedbackStopReason.OUTSIDE_CURRENT_SCOPE;
                    case BOARD_REVIEWS_OFF, NO_AI -> FeedbackStopReason.NO_AI;
                    case CHOOSE_FIRST -> destination == FeedbackDestination.ON_WORK ? FeedbackStopReason.NO_AI : null;
                };
        };
    }

    /**
     * Why the work in this state takes no feedback on it, or null when it does. Only feedback on the work is held: the
     * practice page and the conversation reach the developer alone, so they stay open on merged and draft work.
     * Merged or closed work takes none, because a note there can no longer change it. A draft takes none: review bots
     * wait for the work to be marked ready, and the ready event starts a review of every practice again.
     */
    private static @Nullable FeedbackStopReason stateRefusal(Map<String, String> state, Predicate<LateFact> holds) {
        if ("MERGED".equals(state.get("state"))) return FeedbackStopReason.ITEM_MERGED;
        if ("CLOSED".equals(state.get("state"))) return FeedbackStopReason.ITEM_CLOSED;
        if ("DRAFT".equals(state.get("draftStatus")) || holds.test(LateFact.WORK_STATE_NOT_ACCEPTED))
            return FeedbackStopReason.ITEM_STATE_INELIGIBLE;
        return null;
    }
}
