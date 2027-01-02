package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.StoppedPractices;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoppedPracticesQuery implements StoppedPractices {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewPracticeQueries practices;
    private final FeedbackModeQuery feedbackModes;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> ofReview(long workspaceId, UUID reviewId) {
        return Optional.ofNullable(findStopped(workspaceId, List.of(reviewId)).get(reviewId))
                .orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Set<Long>> ofReviews(long workspaceId, Collection<UUID> reviewIds) {
        return findStopped(workspaceId, reviewIds);
    }

    private Map<UUID, Set<Long>> findStopped(long workspaceId, Collection<UUID> reviewIds) {
        var found = reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds);
        var assigned =
                assignments
                        .findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(workspaceId, reviewIds)
                        .stream()
                        .collect(Collectors.groupingBy(
                                ReviewPractice::getReviewId,
                                Collectors.mapping(ReviewPractice::getPracticeId, Collectors.toSet())));
        var inUse = practices.inUseById(
                workspaceId, assigned.values().stream().flatMap(Set::stream).collect(Collectors.toSet()));
        var boardPractices = found.stream()
                .filter(BoardReviews::is)
                .flatMap(review -> assigned.getOrDefault(review.getId(), Set.of()).stream())
                .distinct()
                .toList();
        var boardPlaces = boardPractices.isEmpty()
                ? Map.<Long, FeedbackPlaces>of()
                : feedbackModes.effectivePlaces(workspaceId, boardPractices);
        Map<UUID, Set<Long>> stopped = new HashMap<>();
        for (var review : found) {
            if (review.getOrigin() == ReviewOrigin.TRIAL) {
                stopped.put(review.getId(), Set.of());
                continue;
            }
            stopped.put(
                    review.getId(),
                    assigned.getOrDefault(review.getId(), Set.of()).stream()
                            .filter(id -> {
                                var practice = inUse.get(id);
                                return (practice != null && practice.stoppedSince(review.getCreatedAt()))
                                        || (BoardReviews.is(review) && !BoardReviews.takes(boardPlaces.get(id)));
                            })
                            .collect(Collectors.toUnmodifiableSet()));
        }
        return stopped;
    }
}
