package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackReviewsService implements FeedbackReviews {
    private final ReviewRepository reviews;
    private final WorkspaceQueries workspaces;
    private final PracticeReviewCoverageService coverage;
    private final ReviewItemRepository memberships;

    @Override
    public Optional<Timing> timing(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> new Timing(review.getOrigin(), review.getOrderedAt()));
    }

    @Override
    public Optional<DeliveryTarget> target(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> new DeliveryTarget(
                        review.getItemId(),
                        review.getItemVersion(),
                        review.getBaseVersion(),
                        review.getOrigin(),
                        review.getKind(),
                        review.getChecks().path(Review.COMMENT_ANSWER)));
    }

    @Override
    public Optional<CompositionTrace> trace(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId).map(FeedbackReviewsService::trace);
    }

    @Override
    public List<CompositionTrace> traces(long workspaceId, Collection<UUID> reviewIds) {
        return reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds).stream()
                .map(FeedbackReviewsService::trace)
                .toList();
    }

    @Override
    public boolean commented(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> review.getChecks().has(Review.COMMENT_ANSWER))
                .isPresent();
    }

    @Override
    public Optional<CommentedReview> endedForComment(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> review.getStatus().isTerminal())
                .flatMap(review ->
                        review.command().map(command -> new CommentedReview(review.getItemId(), command, did(review))));
    }

    private CommentedReview.Did did(Review review) {
        var counts = memberships.stateCounts(review.getWorkspaceId(), review.getId());
        boolean complete = review.getStatus() == ReviewStatus.COMPLETE;
        if (counts.getJudged() > 0 && (complete || review.getStatus() == ReviewStatus.PARTIAL))
            return CommentedReview.Did.REVIEWED;
        return complete && counts.getReused() > 0 && counts.getReused() == counts.getListed()
                ? CommentedReview.Did.KEPT_EVERY_RESULT
                : CommentedReview.Did.NOT_REVIEWED;
    }

    @Override
    public List<SendFacts> sendFacts(long workspaceId, Collection<UUID> reviewIds) {
        return reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds).stream()
                .map(review -> new SendFacts(
                        review.getId(),
                        review.getStatus(),
                        review.getOrigin(),
                        review.getRolloutRevision(),
                        review.getCreatedAt()))
                .toList();
    }

    @Override
    public UUID requireReadable(long workspaceId, UUID reviewId, long readerAccountId, TeamContent content) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(row -> !row.isTrialOfAnother(readerAccountId))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        TeamReaders.require(content, review);
        return review.getId();
    }

    @Override
    public boolean admitsWork(long workspaceId, UUID reviewId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> coverage.admitsWork(workspaceId, coverage.scope(workspace), review.getItemId()))
                .orElse(true);
    }

    private static CompositionTrace trace(Review review) {
        return new CompositionTrace(
                review.getId(), review.getItemVersion(), review.getChecks().path("feedbackComposition"));
    }
}
