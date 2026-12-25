package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells the review's feedback records why the mentor wrote nothing, in the transaction that ends the request or records
 * the event, so no record stays open once nobody writes any more. The feedback on the work and the feedback to the
 * person end each for itself. A text that the same transaction stores replaces the reason, so an end needs no check of
 * what was written. {@link TeamReviewEndings} ends a team's request.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewEndings {
    private final ReviewSilences silences;
    private final OnWorkFeedback onWork;
    private final ReviewKeyLock reviews;
    private final ReviewAuthority authority;

    /**
     * Holds the request's review for the record that its end writes, without waiting. False leaves the request to the
     * next pass: a deletion of the review locks it before it cascades to the request, which the caller holds.
     */
    public boolean tryHold(MentorRequest request) {
        return request.getKind() != MentorRequest.Kind.REVIEW
                || reviews.tryHoldKey(workspace(request), review(request));
    }

    /** A person's or a work place's review request settled. The caller holds the review. */
    public void requestEnded(
            MentorRequest request, MentorRequest.@Nullable EndReason reason, @Nullable ReviewDecision decision) {
        long workspace = workspace(request);
        UUID review = review(request);
        boolean reviewed = reason == MentorRequest.EndReason.REVIEWED;
        var ended = of(reason);
        boolean notAllowed = notAllowed(request.owner(), workspace, review, ended);
        if (notAllowed) ended = SilenceReason.NO_FEEDBACK;
        if (request.owner() instanceof ReviewScope.Personal(long account)) {
            boolean ineligible = reason == MentorRequest.EndReason.CONSENT_CHANGED
                    || reason == MentorRequest.EndReason.OWNER_UNAVAILABLE
                    || notAllowed;
            if (ineligible) ended = SilenceReason.NO_FEEDBACK;
            silences.toPerson(
                    workspace,
                    review,
                    account,
                    ineligible
                            ? SilenceReason.PERSON_NOT_ELIGIBLE
                            : newer(
                                    workspace,
                                    review,
                                    decision == null || !reviewed
                                            ? ended
                                            : ofPage(workspace, review, decision, ended)));
        }
        recordWork(workspace, review, decision, reviewed, ended);
    }

    /** The comment can be answered as soon as the decision for the work is stored. */
    public void workKept(MentorRequest request, ReviewDecision decision) {
        recordWork(workspace(request), review(request), decision, true, SilenceReason.NO_FEEDBACK);
    }

    private void recordWork(
            long workspace, UUID review, @Nullable ReviewDecision decision, boolean reviewed, SilenceReason ended) {
        // A review that was decided without a work outcome is of an item that has no comment from the mentor.
        var onWork = decision == null
                ? withoutDecision(ended)
                : reviewed && decision.work() == ReviewOutcome.NOT_RUN
                        ? SilenceReason.PERSON_ONLY
                        : copiesGone(decision.workRefusal()) ? SilenceReason.NO_FEEDBACK : of(decision.work(), ended);
        endOnWork(workspace, review, onWork);
    }

    /** The reason that the work may show comes first, so a newer review is named whatever that reason was. */
    private void endOnWork(long workspace, UUID review, SilenceReason reason) {
        silences.onWork(workspace, review, newer(workspace, review, reason.onWork()));
    }

    /** The check found that a copy or the handoff is gone, as after an erasure: no failure to write. */
    private static boolean copiesGone(@Nullable CheckRefusal refusal) {
        return refusal == CheckRefusal.COPY_UNAVAILABLE || refusal == CheckRefusal.PLACE_GONE;
    }

    /**
     * A decided review without an outcome for the page had nothing for the person, unless it ended before the page. A
     * refused read of the page lands here too, because the page's session does not say why it is empty. After an expired
     * handoff, nothing tells whether the page was asked, so that end stays neutral.
     */
    private SilenceReason ofPage(long workspace, UUID review, ReviewDecision decision, SilenceReason ended) {
        if (decision.advice() != null) return of(decision.advice(), ended);
        if (decision.work() == ReviewOutcome.SUPERSEDED || decision.work() == ReviewOutcome.HANDOFF_EXPIRED)
            return of(decision.work(), ended);
        return onWork.status(workspace, review)
                        .filter(ReviewStatus.PARTIAL::equals)
                        .isPresent()
                ? SilenceReason.REVIEW_NOT_FINISHED
                : SilenceReason.NOTHING_TO_SAY;
    }

    /** A sealed review's event opens no request, so no attempt ends its records. The caller holds the review's key. */
    public void eventRefused(ReviewScope scope, long workspace, UUID review, MentorEvent.Reason refused) {
        if (scope instanceof ReviewScope.Team) {
            silences.toTeam(workspace, review, refused);
            return;
        }
        // Only an event that waited too long is one that Hephaestus failed to take.
        var ended = refused == MentorEvent.Reason.EXPIRED ? SilenceReason.NOT_WRITTEN : SilenceReason.NO_FEEDBACK;
        boolean notAllowed = notAllowed(scope, workspace, review, ended);
        if (notAllowed) ended = SilenceReason.NO_FEEDBACK;
        if (scope instanceof ReviewScope.Personal(long account)) {
            boolean ineligible = switch (refused) {
                case OWNER_REFUSED, AUTHOR_NOT_CONSENTING, AUTHOR_NOT_MEMBER -> true;
                default -> notAllowed;
            };
            silences.toPerson(
                    workspace,
                    review,
                    account,
                    ineligible ? SilenceReason.PERSON_NOT_ELIGIBLE : newer(workspace, review, ended));
        }
        endOnWork(workspace, review, withoutDecision(ended));
    }

    /** Without a decision about the work, nothing says that a comment was due. */
    private static SilenceReason withoutDecision(SilenceReason ended) {
        return ended == SilenceReason.NOT_WRITTEN ? SilenceReason.NO_FEEDBACK : ended;
    }

    /**
     * Whether what looks like a failure is a person who allows no feedback any more. A request or an event that runs out
     * of time ends without the check of the people that each attempt makes.
     */
    private boolean notAllowed(ReviewScope scope, long workspace, UUID review, SilenceReason ended) {
        return ended == SilenceReason.NOT_WRITTEN && !authority.stillAllowed(scope, workspace, review);
    }

    /** A newer review that took over says more than that nothing was written. */
    private SilenceReason newer(long workspace, UUID review, SilenceReason reason) {
        return (reason == SilenceReason.NOT_WRITTEN || reason == SilenceReason.NO_FEEDBACK)
                        && onWork.superseded(workspace, review)
                ? SilenceReason.NEWER_REVIEW
                : reason;
    }

    /** A new reason does not compile until this says whether Hephaestus failed. */
    private static SilenceReason of(MentorRequest.@Nullable EndReason reason) {
        if (reason == null) return SilenceReason.NO_FEEDBACK;
        return switch (reason) {
            case REVIEW_NOT_COMPLETED -> SilenceReason.REVIEW_NOT_FINISHED;
            case DEADLINE_PASSED,
                    TIMED_OUT,
                    ATTEMPTS_EXHAUSTED,
                    TEMPORARY,
                    DIGEST_CONFLICT,
                    LIMIT_REACHED,
                    PROVIDER_REFUSED,
                    PROVIDER_UNAVAILABLE -> SilenceReason.NOT_WRITTEN;
            case STOPPED,
                    SOURCE_DELETED,
                    AUTHORIZATION_CHANGED,
                    BASIS_CHANGED,
                    CONSENT_CHANGED,
                    NOT_ADMITTED,
                    OWNER_UNAVAILABLE,
                    TEAM_UNAVAILABLE,
                    REVIEWED,
                    ALREADY_ANSWERED,
                    TEAM_AI_NOT_PERMITTED -> SilenceReason.NO_FEEDBACK;
        };
    }

    private static SilenceReason of(@Nullable ReviewOutcome outcome, SilenceReason ended) {
        if (outcome == null) return ended;
        return switch (outcome) {
            case NOTHING_TO_SAY -> SilenceReason.NOTHING_TO_SAY;
            case NO_LINKED_AUTHOR -> SilenceReason.NO_LINKED_AUTHOR;
            case REVIEW_PARTIAL -> SilenceReason.REVIEW_NOT_FINISHED;
            case SUPERSEDED -> SilenceReason.NEWER_REVIEW;
            case VERSION_MOVED -> SilenceReason.WORK_CHANGED;
            case NOT_ENABLED -> SilenceReason.NOT_ENABLED;
            case TEXT_INVALID,
                    CHECK_REFUSED,
                    ANSWER_INVALID,
                    DIGEST_CONFLICT,
                    LIMIT_REACHED,
                    TIMED_OUT,
                    NO_CAPACITY,
                    TOO_LONG,
                    PROVIDER_UNAVAILABLE,
                    PROVIDER_REFUSED,
                    TOO_LARGE,
                    OUTPUT_LIMIT -> SilenceReason.NOT_WRITTEN;
            // An erasure can take the handoff, and the gate can refuse for an answer of the person. Neither outcome
            // keeps that apart from a failure, and a private cause must never read as one.
            case HANDOFF_EXPIRED, GATE_REFUSED, OWNER_UNAVAILABLE, OWNER_DISMISSED -> SilenceReason.NO_FEEDBACK;
            // The stored text replaces it. A text withheld at once has its own reason, so a later failure says nothing
            // of it.
            case WRITTEN, SUBMITTED -> SilenceReason.NO_FEEDBACK;
            case NO_CHECK_IN, NOT_RUN -> ended;
        };
    }

    private static long workspace(MentorRequest request) {
        return Objects.requireNonNull(request.getWorkspaceId(), "A review request names its workspace");
    }

    private static UUID review(MentorRequest request) {
        return Objects.requireNonNull(request.getReviewId(), "A review request names its review");
    }
}
