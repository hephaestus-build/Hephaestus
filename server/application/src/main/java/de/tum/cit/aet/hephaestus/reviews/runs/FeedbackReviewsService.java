package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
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
    private final ReviewWorkflows workflows;
    private final WorkReadAccess access;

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
    public Optional<CommentedReview> endedForComment(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> review.getStatus().isTerminal())
                .flatMap(review ->
                        review.command().map(command -> new CommentedReview(review.getItemId(), command, did(review))));
    }

    private CommentedReview.Did did(Review review) {
        boolean answered = workflows.of(review.getWorkspaceId(), review.getId()).stream()
                .anyMatch(workflow -> workflow.state() == ReviewWorkflowState.ANSWERED);
        boolean complete = review.getStatus() == ReviewStatus.COMPLETE;
        return answered && (complete || review.getStatus() == ReviewStatus.PARTIAL)
                ? CommentedReview.Did.REVIEWED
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
    public UUID requireReadable(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(row -> access.permitsInHistory(row, readerAccountId) && BoardReviews.shown(row))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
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
