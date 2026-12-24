package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.io.Serial;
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
 * <p>The checked feedback for the work goes through {@link OnWorkFeedback} in the transaction that stores its outcome:
 * for an author the step before the page ({@link #workKept}), for a work place the commit. A refused package rolls that
 * transaction back. For a team, a commit that answers the request writes the post in the review's team thread. From the
 * same checked reply, it can also revise or retire the team's guidance. A person's advice and contact are not written in
 * this layer.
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
    private final PracticePageCompositions pages;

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

    /**
     * Neither call reads a packet. The work call reads the review's work place, whose handoff digest the work check
     * checks. The page call reads the person's own results, which the page check reads again.
     */
    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return List.of();
    }

    /**
     * Each call's answer is checked against what its session read, and preparation admits its feedback inside the
     * transaction that stores it. That transaction rechecks only the sealed job's receipt, on which both sessions
     * indexed every copy they read: feedback composed from the words of a person erased since is not stored. The work's
     * part is stored before the page's session reads anything, so no copy of that session can stop it. The transaction
     * holds the copy fence, so an erasure that starts after this check waits for it. A decision that carries no feedback
     * holds no words.
     */
    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (request.owner() instanceof ReviewScope.Team && !teamShaped(outcome)) {
            // A team review writes no work comment, advice or contact, so a personal decision here is a defect: its
            // drafts would reach the work, and an answer without a post code would hide why nothing was posted.
            throw new IllegalArgumentException("A team review ends with its post code only, not " + outcome);
        }
        if (outcome instanceof Outcome.Reviewed(var _, var work, var page)) {
            if (!(request.owner() instanceof ReviewScope.Personal) || (work.isEmpty() && page.isEmpty())) return true;
            @Nullable SealedReviewRef review = sealed(request);
            return review != null && pages.vouches(review);
        }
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

    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        submit(request, attempt, outcome, state);
        if (state.settled()) decided(request);
    }

    /**
     * Submits the checked feedback for the work, then for the practice page, each when the decision submits it and this
     * commit answered the request. A refusal of the work's feedback throws {@link OnWorkFeedback.Refused}, and one of
     * the page's throws {@link PageRefused}; either rolls the commit back, and the runner commits again with the refusal
     * as that outcome. Every other decision writes nothing but the request's outcome codes.
     */
    private void submit(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        if (outcome instanceof Outcome.TeamReviewed reviewed) {
            // The post goes with the answer: a fenced or already answered request writes none.
            if (state == MentorRequest.State.ANSWERED && request.getState() != MentorRequest.State.ANSWERED) {
                seal.committed(request, attempt, reviewed);
            }
            return;
        }
        if (!(outcome instanceof Outcome.Reviewed(ReviewDecision decision, var work, var page))
                || (work.isEmpty() && page.isEmpty())
                || state != MentorRequest.State.ANSWERED
                // Answered before this commit: another writer settled it, and this attempt was fenced.
                || request.getState() == MentorRequest.State.ANSWERED) return;
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) throw new IllegalStateException("An answered review request names no sealed review");
        submitWork(review, decision, work);
        if (!page.isEmpty() && Outcome.Reviewed.submits(decision.advice())) {
            try {
                // One draft for each practice that the person did not meet, which can be more than one package holds.
                for (int from = 0; from < page.size(); from += OnWorkFeedback.MAX_DRAFTS) {
                    var _ = onWork.submit(
                            review.workspaceId(),
                            review.reviewId(),
                            page.subList(from, Math.min(page.size(), from + OnWorkFeedback.MAX_DRAFTS)));
                }
            } catch (OnWorkFeedback.Refused refused) {
                throw new PageRefused(refused);
            }
        }
    }

    /** Submits the checked feedback for the work. A refusal throws {@link OnWorkFeedback.Refused}, as at the commit. */
    @Override
    public void workKept(MentorRequest request, Outcome.Reviewed work) {
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) throw new IllegalStateException("A held review request names no sealed review");
        submitWork(review, work.decision(), work.work());
        onWork.decided(review.workspaceId(), review.reviewId());
    }

    private void submitWork(SealedReviewRef review, ReviewDecision decision, List<FeedbackDraft> work) {
        if (work.isEmpty() || !Outcome.Reviewed.submits(decision.work())) return;
        var _ = onWork.submit(review.workspaceId(), review.reviewId(), work);
    }

    /** Preparation refused the practice page's feedback; the work's feedback was not refused. */
    static final class PageRefused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final OnWorkFeedback.Reason reason;

        PageRefused(OnWorkFeedback.Refused refused) {
            super(refused.getMessage(), refused);
            this.reason = refused.reason();
        }

        OnWorkFeedback.Reason reason() {
            return reason;
        }
    }

    /** A team decision names only what became of the post, and carries no work. */
    static boolean teamShaped(Outcome outcome) {
        @Nullable
        ReviewDecision decision = switch (outcome) {
            case Outcome.Reviewed(ReviewDecision d, var work, var page) -> work.isEmpty() && page.isEmpty() ? d : null;
            case Outcome.TeamReviewed(ReviewDecision d, var _, var _) -> d;
            default -> null;
        };
        return decision != null && decision.work() == null && decision.contact() == null && decision.post() != null;
    }

    /** A review that settled with no outcome records it as not run, which the settlement writes. */
    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {
        decided(request);
    }

    /** Nothing more comes for the work from this request. A team's review never posts on the work. */
    private void decided(MentorRequest request) {
        if (request.owner() instanceof ReviewScope.Team) return;
        source(request).ifPresent(review -> onWork.decided(review.getWorkspaceId(), review.getReviewId()));
    }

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
        return source(request).flatMap(ReviewKindRules::ref).orElse(null);
    }

    private Optional<MentorReviewRepository.Sealed> source(MentorRequest request) {
        return switch (request.owner()) {
            case ReviewScope.Personal(long account) -> rows.sealedOf(account, request.getId());
            case ReviewScope.WorkPlace(long workspace, long place) ->
                places.sealedOf(workspace, place, request.getId());
            case ReviewScope.Team(long workspace, UUID team) -> rows.sealedOfTeam(workspace, team, request.getId());
        };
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
