package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * A sealed review's request (ADR 0160): its owner must still be allowed to act on the review, and its route comes from
 * the workspace's review assignment. Every decision in this layer is silent, so a review reads nothing and its commit
 * writes nothing beyond the request's outcome codes.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewKindRules implements MentorRequestKindRules {
    private final MentorReviewRepository rows;
    private final ReviewAuthority authority;
    private final ObjectProvider<ReviewRouteAdmission> routes;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.REVIEW;
    }

    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        @Nullable SealedReviewRef review = sealed(request);
        @Nullable ReviewRouteAdmission port = routes.getIfAvailable();
        if (review == null) return new RouteAdmission.Refused("REVIEW_GONE");
        if (port == null) return new RouteAdmission.Refused("UNWIRED");
        return port.admitReview(request.owner(), review);
    }

    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt) {
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        return authority.refusal(request.owner(), review).map(ReviewKindRules::end);
    }

    /** A silent decision reads no packet. */
    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return List.of();
    }

    /** A silent decision reads nothing, so nothing it read can have changed. */
    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (outcome instanceof Outcome.Reviewed) return true;
        throw new IllegalArgumentException("A review request ends with a review decision, not " + outcome);
    }

    /** A silent decision writes nothing but the request's outcome codes, which the commit records. */
    @Override
    public void committed(
            MentorRequest request,
            MentorAttempt attempt,
            Outcome outcome,
            MentorAttempt.EndReason end,
            MentorRequest.State state) {}

    /** A review that settled with no outcome records it as not run, which the settlement writes. */
    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {}

    private @Nullable SealedReviewRef sealed(MentorRequest request) {
        if (!(request.owner() instanceof ReviewScope.Personal(long account))) {
            return null;
        }
        return rows.sealedOf(account, request.getId())
                .filter(found -> found.getAdmissionDigest() != null)
                .map(found -> new SealedReviewRef(
                        found.getWorkspaceId(),
                        found.getReviewId(),
                        found.getJobId(),
                        Objects.requireNonNull(found.getAdmissionDigest())))
                .orElse(null);
    }

    private static MentorRequest.EndReason end(Reason refused) {
        return switch (refused) {
            case AUTHOR_NOT_CONSENTING -> MentorRequest.EndReason.CONSENT_CHANGED;
            case AUTHOR_NOT_MEMBER, OWNER_REFUSED -> MentorRequest.EndReason.OWNER_UNAVAILABLE;
            default -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
        };
    }
}
