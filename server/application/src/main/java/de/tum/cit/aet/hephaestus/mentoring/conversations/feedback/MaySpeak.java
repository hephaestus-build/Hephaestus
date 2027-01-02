package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Whether feedback may be said on the work. The order of the refusals is behavior: the first one is the reason that is
 * read. {@link FeedbackGate} collects the facts.
 */
final class MaySpeak {
    private MaySpeak() {}

    /**
     * @param review null when the review is gone
     * @param policyFound whether the workspace has a policy for the author
     * @param sharedOffSinceReview whether shared conversations were turned off after the review started
     * @param deliveryEnabled whether the author wants comments on their work
     * @param sharedOff whether shared conversations are off now
     */
    record Facts(
            @Nullable Review review,
            boolean policyFound,
            boolean sharedOffSinceReview,
            boolean inScope,
            boolean deliveryEnabled,
            boolean sharedOff) {}

    /** @param answer whether work for the author may go on */
    record Review(ReviewStatus status, ReviewOrigin origin, ServingAnswer answer) {}

    /** The work as it is now. */
    sealed interface Work {
        record Read(Map<String, String> state) implements Work {}

        record Unavailable(FeedbackStopReason reason) implements Work {}
    }

    /** Facts that can cost a read. {@link #refusal} asks for one only when no earlier refusal holds. */
    interface Reads {
        /** The workspace lets no feedback through, whoever it is for. */
        boolean workspaceOff();

        boolean personRemoved();

        Work work();

        /** Whether the version that the review read is still the version of the work. */
        Currentness version();

        /** The tool refuses this server's access to the work for now. */
        boolean workRefusedForNow();

        boolean takesComments();

        boolean restoreHold();
    }

    /** Why it may not be said, or null when it may. */
    static @Nullable FeedbackStopReason refusal(Facts facts, Reads reads) {
        var review = facts.review();
        if (review == null || review.status() == ReviewStatus.CANCELLED) return FeedbackStopReason.REVIEW_CANCELLED;
        if (review.origin() == ReviewOrigin.BACKFILL) return FeedbackStopReason.BACKFILL_QUIET;
        // Before every reason about the person, so that a workspace that delivers nothing gives one reason for
        // everybody.
        if (!facts.policyFound() || (!(review.answer() instanceof ServingAnswer.Go) && reads.workspaceOff()))
            return FeedbackStopReason.WORKSPACE_DISABLED;
        if (facts.sharedOffSinceReview()) return FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        if (!facts.inScope()) return FeedbackStopReason.OUTSIDE_CURRENT_SCOPE;
        if (reads.personRemoved()) return FeedbackStopReason.PERSON_SUPPRESSED;
        var refused = answerRefusal(review.answer());
        if (refused != null) return refused;
        if (!facts.deliveryEnabled()) return FeedbackStopReason.DELIVERY_OFF;
        // Work that cannot be read cannot prove its version either: say why, never that it changed.
        var work = reads.work();
        if (work instanceof Work.Unavailable(FeedbackStopReason reason)) return reason;
        switch (reads.version()) {
            case STALE -> {
                return FeedbackStopReason.WORK_CHANGED;
            }
            case UNVERIFIABLE -> {
                return reads.workRefusedForNow()
                        ? FeedbackStopReason.ITEM_NOT_VISIBLE
                        : FeedbackStopReason.UNCORROBORATED;
            }
            case CURRENT -> {}
        }
        if (work instanceof Work.Read(Map<String, String> state)) {
            var closed = stateRefusal(state);
            if (closed != null) return closed;
        }
        if (!reads.takesComments()) return FeedbackStopReason.ITEM_STATE_INELIGIBLE;
        if (facts.sharedOff()) return FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        return reads.restoreHold() ? FeedbackStopReason.INSTANCE_SILENCED : null;
    }

    /** What stops the feedback for its author, or null when it may go on. */
    static @Nullable FeedbackStopReason answerRefusal(ServingAnswer answer) {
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
                    case BOARD_REVIEWS_OFF, NO_AI, CHOOSE_FIRST -> FeedbackStopReason.NO_AI;
                };
        };
    }

    /**
     * Why the work in this state takes no comment, or null when it does. Merged or closed work takes none, because a
     * comment there can no longer change it. A draft takes none: its author did not ask for a review yet, and the ready
     * event starts one.
     */
    private static @Nullable FeedbackStopReason stateRefusal(Map<String, String> state) {
        if ("MERGED".equals(state.get("state"))) return FeedbackStopReason.ITEM_MERGED;
        if ("CLOSED".equals(state.get("state"))) return FeedbackStopReason.ITEM_CLOSED;
        return "DRAFT".equals(state.get("draftStatus")) ? FeedbackStopReason.ITEM_STATE_INELIGIBLE : null;
    }
}
