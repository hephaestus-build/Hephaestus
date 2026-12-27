package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Rechecks the team's authority, review and model before a call and before storing its post and guidance. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewKindRules implements MentorRequestKindRules {
    private final MentorReviewRepository rows;
    private final ReviewAuthority authority;
    private final ReviewRouteAdmission routes;
    private final OnWorkFeedback onWork;
    private final TeamAiReviewCheck teamAi;
    private final TeamSealCommit seal;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.REVIEW;
    }

    @Override
    public boolean serves(OwnerKind owner) {
        return owner == OwnerKind.TEAM;
    }

    @Override
    public void holdSources(long account, UUID request) {}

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

    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return List.of();
    }

    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (!(request.owner() instanceof ReviewScope.Team))
            throw new IllegalArgumentException("Only a team can receive a post");
        if (outcome instanceof Outcome.Reviewed) return true;
        if (outcome instanceof Outcome.TeamReviewed reviewed) return seal.basisCurrent(attempt, reviewed);
        throw new IllegalArgumentException("Only a team review decision can settle a review");
    }

    /**
     * Writes the guidance changes of an answered seal post and returns its decision with what became of them, before
     * the commit settles the request. See {@link TeamSealCommit#writeGuidance}.
     */
    ReviewDecision writeGuidance(Outcome.TeamReviewed reviewed) {
        var decision = reviewed.decision();
        return new ReviewDecision(seal.writeGuidance(reviewed), decision.post());
    }

    /** Whether what a team call read is still read, which the send fence asks before the call leaves. */
    boolean readCurrent(ReviewScope.Team team, UUID reviewId, List<BasisEdge> read) {
        return seal.readCurrent(team, reviewId, read);
    }

    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        // A fenced attempt can see a request answered by another writer.
        if (outcome instanceof Outcome.TeamReviewed reviewed
                && state == MentorRequest.State.ANSWERED
                && request.getState() != MentorRequest.State.ANSWERED) seal.committed(request, attempt, reviewed);
    }

    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {}

    /**
     * The reviews that a team's commit locks before its request: the request's own review. A decision that rests on
     * earlier reviews adds them.
     */
    @Override
    public List<UUID> teamReviews(UUID review, Outcome outcome) {
        if (!(outcome instanceof Outcome.TeamReviewed reviewed)) return List.of(review);
        return Stream.concat(Stream.of(review), seal.reviews(reviewed).stream())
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
        return request.owner() instanceof ReviewScope.Team team
                ? sealedOfTeam(team, request.getId()).orElse(null)
                : null;
    }

    static Optional<SealedReviewRef> ref(MentorReviewRepository.Sealed found) {
        @Nullable String digest = found.getAdmissionDigest();
        return digest == null
                ? Optional.empty()
                : Optional.of(
                        new SealedReviewRef(found.getWorkspaceId(), found.getReviewId(), found.getJobId(), digest));
    }

    private static MentorRequest.EndReason end(Reason refused) {
        return switch (refused) {
            case TEAM_NOT_ADMITTED -> MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED;
            default -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
        };
    }
}
