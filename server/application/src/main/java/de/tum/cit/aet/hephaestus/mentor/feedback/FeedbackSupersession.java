package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.List;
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
