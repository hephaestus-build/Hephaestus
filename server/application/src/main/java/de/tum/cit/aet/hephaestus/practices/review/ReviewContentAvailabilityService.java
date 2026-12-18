package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonResultSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The review routes' rule on withheld content, for the readers of other modules. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewContentAvailabilityService implements ReviewContentAvailability {

    private final ReviewRepository reviews;
    private final ResultRepository results;
    private final ReviewContentStates states;
    private final PersonResultSuppression freezes;

    @Override
    @Transactional(readOnly = true)
    public boolean available(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> shown(workspaceId, List.of(review)).contains(reviewId))
                // Only a trial's report has an erasure store of its own. The freeze is on the trial row, so it holds
                // after retention deleted the trial's review jobs, while the erasure still waits to clear the report.
                .filter(review -> review.getOrigin() != ReviewOrigin.TRIAL
                        || freezes.suppressedTrialsInSnapshot(List.of(reviewId)).isEmpty())
                .isPresent();
    }

    @Override
    public Set<UUID> withheldResults(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Set.of();
        var found = results.findByWorkspaceIdAndIdIn(workspaceId, resultIds);
        var shown = shown(
                workspaceId,
                reviews.findByWorkspaceIdAndIdIn(
                        workspaceId,
                        found.stream().map(Result::getReviewId).distinct().toList()));
        var withheld = new HashSet<>(resultIds);
        found.forEach(result -> {
            if (shown.contains(result.getReviewId())) withheld.remove(result.getId());
        });
        // An active erasure deletes a frozen result in a later step than the rows that name its people (#5223).
        withheld.addAll(freezes.suppressedResultsInSnapshot(resultIds));
        return withheld;
    }

    private Set<UUID> shown(long workspaceId, Collection<Review> page) {
        return states.onMemberRoutes(workspaceId, page, states.reviewedVersions(workspaceId, page)).entrySet().stream()
                .filter(state -> state.getValue() == ReviewContentState.SHOWN)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }
}
