package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * A sealed review's request (ADR 0160), owned by its author, by its work place or by a project team: its owner must
 * still be allowed to act on the review, and its route comes from the workspace's review assignment. Its commit holds
 * the review at position 4 (RV3 § 4).
 *
 * <p>For an author or a work place, the commit submits the checked feedback for the work through
 * {@link OnWorkFeedback}, inside the commit: a refused package rolls the whole commit back. For a team, a commit that
 * answers the request writes the post in the review's team thread. From the same checked reply, it can also revise or
 * retire the team's guidance. A person's advice and contact are not written in this layer.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewKindRules implements MentorRequestKindRules {
    private final MentorReviewRepository rows;
    private final MentorWorkPlaceRepository places;
    private final ReviewAuthority authority;
    private final ReviewRouteAdmission routes;
    private final OnWorkFeedback onWork;
    private final TeamAiReviewCheck teamAi;
    private final TeamSealCommit seal;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.REVIEW;
    }

    /** The review, as feedback preparation takes it, so the commit's submit waits for nothing after the request. */
    @Override
    public void holdSources(long account, UUID request) {
        rows.sealedOf(account, request).ifPresent(found -> {
            var _ = onWork.hold(found.getWorkspaceId(), found.getReviewId());
        });
    }

    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) return new RouteAdmission.Refused("REVIEW_GONE");
        return routes.admitReview(request.owner(), review);
    }

    /**
     * How the review ended, then the owner's authority over the review, then the team AI rule, then, once a route is
     * frozen, whether the review still routes to it. It runs at prepare, at the send fence and at the commit, so a
     * narrowed AI choice, a team AI rule turned off, or a repointed or disabled model stops the call and the feedback.
     * The claim never hands out a request whose review still runs, so only a complete or partial review is decided: a
     * failed or cancelled one ends the request before any route is frozen or any model is called.
     */
    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt) {
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        if (onWork.status(review.workspaceId(), review.reviewId())
                .filter(status -> status != ReviewStatus.COMPLETE && status != ReviewStatus.PARTIAL)
                .isPresent()) return Optional.of(MentorRequest.EndReason.REVIEW_NOT_COMPLETED);
        var refused = authority.refusal(request.owner(), review).map(ReviewKindRules::end);
        if (refused.isPresent()) return refused;
        if (!teamAi.permits(review.workspaceId(), review.reviewId()))
            return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        @Nullable FrozenRoute route = MentorAttempts.frozen(attempt);
        if (route != null && !routes.routes(request.owner(), review, route))
            return Optional.of(MentorRequest.EndReason.NOT_ADMITTED);
        return Optional.empty();
    }

    /**
     * The seal can come before the review's job ends, and the job can still record results. The decision waits for the
     * review to end, so it reads every result and the review's final status.
     */
    @Override
    public boolean waiting(MentorRequest request) {
        @Nullable SealedReviewRef review = sealed(request);
        return review != null
                && onWork.status(review.workspaceId(), review.reviewId())
                        .filter(status -> !status.isTerminal())
                        .isPresent();
    }

    /** The work call reads the review's work place, not a packet: its handoff digest is checked by the work check. */
    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return List.of();
    }

    /**
     * The work call's read is checked against the handoff by the work check, and preparation admits its feedback inside
     * the commit, so the commit itself has nothing more to recheck.
     */
    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (request.owner() instanceof ReviewScope.Team && !teamShaped(outcome)) {
            // A team review writes no work comment, advice or contact, so a personal decision here is a defect: its
            // drafts would reach the work, and an answer without a post code would hide why nothing was posted.
            throw new IllegalArgumentException("A team review ends with its post code only, not " + outcome);
        }
        if (outcome instanceof Outcome.Reviewed) return true;
        if (outcome instanceof Outcome.TeamReviewed reviewed && request.owner() instanceof ReviewScope.Team) {
            return seal.basisCurrent(attempt, reviewed);
        }
        throw new IllegalArgumentException("A review request ends with a review decision, not " + outcome);
    }

    /**
     * Writes the guidance changes of an answered seal post and returns its decision with what became of them, before
     * the commit settles the request. See {@link TeamSealCommit#writeGuidance}.
     */
    ReviewDecision writeGuidance(Outcome.TeamReviewed reviewed) {
        var decision = reviewed.decision();
        return new ReviewDecision(decision.work(), seal.writeGuidance(reviewed), decision.contact(), decision.post());
    }

    /** Whether what a team call read is still read, which the send fence asks before the call leaves. */
    boolean readCurrent(ReviewScope.Team team, UUID reviewId, List<BasisEdge> read) {
        return seal.readCurrent(team, reviewId, read);
    }

    /**
     * Submits the checked feedback for the work when the decision submits it and this commit answered the request.
     * A refusal throws {@link OnWorkFeedback.Refused}, which rolls the commit back; the runner commits again with the
     * refusal as the work outcome. Every other decision writes nothing but the request's outcome codes.
     */
    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        if (outcome instanceof Outcome.TeamReviewed reviewed) {
            // The post goes with the answer: a fenced or already answered request writes none.
            if (state == MentorRequest.State.ANSWERED && request.getState() != MentorRequest.State.ANSWERED) {
                seal.committed(request, attempt, reviewed);
            }
            return;
        }
        if (!(outcome instanceof Outcome.Reviewed(ReviewDecision decision, List<FeedbackDraft> work))
                || work.isEmpty()
                || !Outcome.Reviewed.submits(decision)
                || state != MentorRequest.State.ANSWERED
                // Answered before this commit: another writer settled it, and this attempt was fenced.
                || request.getState() == MentorRequest.State.ANSWERED) return;
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) throw new IllegalStateException("An answered review request names no sealed review");
        var _ = onWork.submit(review.workspaceId(), review.reviewId(), work);
    }

    /** A team decision names only what became of the post, and carries no work. */
    static boolean teamShaped(Outcome outcome) {
        @Nullable
        ReviewDecision decision = switch (outcome) {
            case Outcome.Reviewed(ReviewDecision d, List<FeedbackDraft> work) -> work.isEmpty() ? d : null;
            case Outcome.TeamReviewed(ReviewDecision d, var _, var _) -> d;
            default -> null;
        };
        return decision != null && decision.work() == null && decision.contact() == null && decision.post() != null;
    }

    /** A review that settled with no outcome records it as not run, which the settlement writes. */
    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {}

    /**
     * The reviews that a team's commit locks before its request: the request's own review. A decision that rests on
     * earlier reviews adds them.
     */
    List<UUID> teamReviews(@Nullable UUID review, Outcome outcome) {
        var own = review == null ? List.<UUID>of() : List.of(review);
        if (!(outcome instanceof Outcome.TeamReviewed reviewed)) return own;
        return Stream.concat(own.stream(), seal.reviews(reviewed).stream())
                .distinct()
                .toList();
    }

    /** The sealed review that a team's request answers, while its event still names the admission of the seal. */
    Optional<SealedReviewRef> sealedOfTeam(ReviewScope.Team team, UUID requestId) {
        return rows.sealedOfTeam(team.workspaceId(), team.teamId(), requestId).flatMap(ReviewKindRules::ref);
    }

    /** The sealed review that the request answers, read under the binding of the request's owner. */
    @Nullable
    SealedReviewRef sealed(MentorRequest request) {
        var found = switch (request.owner()) {
            case ReviewScope.Personal(long account) -> rows.sealedOf(account, request.getId());
            case ReviewScope.WorkPlace(long workspace, long place) ->
                places.sealedOf(workspace, place, request.getId());
            case ReviewScope.Team(long workspace, UUID team) -> rows.sealedOfTeam(workspace, team, request.getId());
        };
        return found.flatMap(ReviewKindRules::ref).orElse(null);
    }

    /** The sealed review of a request row, while its event still names the admission that the seal recorded. */
    static Optional<SealedReviewRef> ref(MentorReviewRepository.Sealed found) {
        @Nullable String digest = found.getAdmissionDigest();
        return digest == null
                ? Optional.empty()
                : Optional.of(
                        new SealedReviewRef(found.getWorkspaceId(), found.getReviewId(), found.getJobId(), digest));
    }

    private static MentorRequest.EndReason end(Reason refused) {
        return switch (refused) {
            case AUTHOR_NOT_CONSENTING -> MentorRequest.EndReason.CONSENT_CHANGED;
            case AUTHOR_NOT_MEMBER, OWNER_REFUSED -> MentorRequest.EndReason.OWNER_UNAVAILABLE;
            case TEAM_NOT_ADMITTED -> MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED;
            default -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
        };
    }
}
