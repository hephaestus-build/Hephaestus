package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialReviewsService implements TrialReviews {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;

    @Override
    public Optional<Trial> find(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> new Trial(
                        review.getId(),
                        review.getOrigin(),
                        review.getRequestedById(),
                        review.getAudience(),
                        review.getAudienceTeamId(),
                        review.getItemId(),
                        review.getItemVersion(),
                        review.getVersionKind(),
                        review.getStatus(),
                        review.getStopReason(),
                        review.getCreatedAt(),
                        review.getCompletedAt(),
                        review.getReport()));
    }

    @Override
    public List<TrialPractice> practices(long workspaceId, UUID reviewId) {
        return practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId).stream()
                .map(practice -> new TrialPractice(practice.getPracticeId(), practice.getPracticeVersionId()))
                .toList();
    }

    @Override
    public List<TrialItem> items(long workspaceId, UUID reviewId) {
        return items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                .map(item -> new TrialItem(item.getState(), item.getReason(), item.getDetail()))
                .toList();
    }

    @Override
    public List<TriedVersion> finished(long workspaceId, Set<Long> versionIds, long requesterId) {
        if (versionIds.isEmpty()) return List.of();
        return reviews.versionsWithFinishedTrial(workspaceId, versionIds, requesterId).stream()
                .map(row -> new TriedVersion(row.getVersionId(), row.getRequesterTrialId()))
                .toList();
    }

    @Override
    public boolean ranToTheEnd(long workspaceId, Set<Long> versionIds) {
        return !versionIds.isEmpty() && reviews.existsTrialRunToTheEnd(workspaceId, versionIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAll(long workspaceId, long practiceId) {
        reviews.deleteTrialsOf(workspaceId, practiceId);
    }
}
