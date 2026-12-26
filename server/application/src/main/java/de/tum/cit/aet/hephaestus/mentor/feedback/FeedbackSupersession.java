package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackSupersession {
    private final FeedbackRepository feedback;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopyRepository copies;
    private final FeedbackVisibilityService visibility;
    private final FeedbackBasisRepository basis;
    private final ResultRepository results;
    private final ReviewRepository reviews;

    public boolean canReplaceConversation(long workspaceId, UUID previousId, long developerId, long practiceId) {
        var previous = feedback.lockByIdAndWorkspaceId(previousId, workspaceId).orElse(null);
        Long practice = previous == null ? null : replaceablePractice(previous, developerId);
        return practice != null && practice == practiceId;
    }

    /** Queued conversation feedback and the practice that it may be replaced for. */
    public record Queued(UUID id, long practiceId) {}

    /**
     * The newest conversation feedback that an earlier review queued for this developer about the practice of
     * {@code primaryResultId}, read without a lock. The pieces of one review each raise their own point, so none of
     * them takes another's place.
     */
    public Optional<Queued> queuedConversation(
            long workspaceId, long developerId, UUID primaryResultId, UUID reviewId) {
        Long practice = practice(workspaceId, List.of(primaryResultId), primaryResultId.toString());
        if (practice == null) return Optional.empty();
        return feedback
                .findByWorkspaceIdAndDeveloperIdAndDestinationAndStateOrderByCreatedAtDescIdDesc(
                        workspaceId, developerId, FeedbackDestination.CONVERSATION, FeedbackState.READY)
                .stream()
                .filter(queued -> !queued.getReviewId().equals(reviewId))
                .filter(queued -> Objects.equals(replaceablePractice(queued, developerId, reviewId), practice))
                .map(queued -> new Queued(queued.getId(), practice))
                .findFirst();
    }

    /**
     * The practice queued conversation feedback may still be replaced for: its recorded primary result's practice, or
     * else the one practice all its support shares. Null when the piece cannot be replaced.
     */
    @Nullable
    Long replaceablePractice(Feedback previous, long developerId) {
        return replaceablePractice(previous, developerId, null);
    }

    private @Nullable Long replaceablePractice(Feedback previous, long developerId, @Nullable UUID laterReview) {
        long workspaceId = previous.getWorkspaceId();
        UUID previousId = previous.getId();
        if (previous.getDeveloperId() != developerId
                || previous.getDestination() != FeedbackDestination.CONVERSATION
                || previous.getState() != FeedbackState.READY
                || previous.getDeliveredAt() != null
                || visibility.withdrawn(workspaceId, previousId)
                || copies.hasWriteFence(workspaceId, previousId)) return null;
        var ids = basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspaceId, previousId).stream()
                .map(FeedbackBasis::getResultId)
                .distinct()
                .toList();
        var review = reviews.findBefore(workspaceId, previous.getReviewId(), laterReview)
                .orElse(null);
        // A team review's feedback is never another review's to replace (ADR 0167 decision 3).
        if (review == null || !TeamAudience.shown(review)) return null;
        var primary = review.getChecks()
                .path("feedbackComposition")
                .path(previousId.toString())
                .path("primaryResultId");
        return practice(workspaceId, ids, primary.isString() ? primary.asString() : null);
    }

    /** The one practice of these results, or of the primary one among them; null without exactly one. */
    private @Nullable Long practice(long workspaceId, List<UUID> ids, @Nullable String primary) {
        var practices = results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .filter(result -> primary == null || result.getId().toString().equals(primary))
                .map(Result::getPracticeId)
                .distinct()
                .toList();
        return practices.size() == 1 ? practices.getFirst() : null;
    }

    @Transactional
    public boolean replaceOpen(long workspaceId, UUID previousId, UUID nextId) {
        if (previousId.equals(nextId)) return false;
        var first = feedback.lockByIdAndWorkspaceId(
                        previousId.toString().compareTo(nextId.toString()) < 0 ? previousId : nextId, workspaceId)
                .orElseThrow();
        var second = feedback.lockByIdAndWorkspaceId(
                        previousId.toString().compareTo(nextId.toString()) < 0 ? nextId : previousId, workspaceId)
                .orElseThrow();
        var prior = first.getId().equals(previousId) ? first : second;
        var next = first.getId().equals(nextId) ? first : second;
        if (prior.getDeveloperId() != next.getDeveloperId()
                || prior.getDestination() != next.getDestination()
                || prior.getDestination() == FeedbackDestination.ON_WORK)
            throw new IllegalArgumentException("Replacement must address the same private destination and developer.");
        if (next.getState() != FeedbackState.READY && next.getState() != FeedbackState.DELIVERED) return false;
        if ((prior.getState() != FeedbackState.READY && prior.getState() != FeedbackState.DELIVERED)
                || visibility.withdrawn(workspaceId, previousId)
                || (prior.getDestination() == FeedbackDestination.CONVERSATION
                        && copies.hasWriteFence(workspaceId, previousId))) return false;
        feedback.recordReplacement(workspaceId, nextId, previousId);
        outcomes.update(prior, FeedbackState.REPLACED, null, prior.getDeliveredAt());
        return true;
    }
}
