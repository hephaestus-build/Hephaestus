package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewFeedbackCountsAdapter implements ReviewFeedbackCounts {
    private final ReviewFeedbackCountQuery counts;
    private final FeedbackFiguresRepository figures;

    @Override
    public Overview overview(long workspaceId, Instant from, Instant to, Long[] bucketStarts) {
        var withheld = new HashMap<String, Integer>();
        var delivery = new HashMap<String, Integer>();
        for (var stop : figures.stops(workspaceId, from, to)) {
            (stop.delivery() ? delivery : withheld).put(stop.reason(), stop.amount());
        }
        return new Overview(
                figures.states(workspaceId, from, to),
                figures.buckets(workspaceId, from, to, bucketStarts),
                withheld,
                delivery);
    }

    @Override
    public Map<UUID, FirstTimes> firstTimes(long workspaceId, Collection<UUID> reviewIds) {
        return figures.firstTimes(workspaceId, reviewIds).stream()
                .collect(Collectors.toMap(FirstTimes::reviewId, row -> row));
    }

    @Override
    public Withheld withheldAfterMerge(long workspaceId, Instant from, Instant to) {
        return figures.withheldAfterMerge(workspaceId, from, to);
    }

    @Override
    public Map<UUID, Counts> byReview(long workspaceId, Collection<UUID> reviewIds) {
        return tally(counts.ofReviews(workspaceId, reviewIds));
    }

    @Override
    public Map<UUID, Counts> byResult(long workspaceId, Collection<UUID> resultIds) {
        return tally(counts.ofResults(workspaceId, resultIds));
    }

    private static Map<UUID, Counts> tally(List<ReviewFeedbackCountQuery.StateCount> rows) {
        var byOwner = new HashMap<UUID, Map<FeedbackState, Integer>>();
        for (var row : rows) {
            byOwner.computeIfAbsent(row.owner(), ignored -> new EnumMap<>(FeedbackState.class))
                    .put(row.state(), Math.toIntExact(row.count()));
        }
        var tallies = new HashMap<UUID, Counts>();
        byOwner.forEach((id, states) -> tallies.put(id, counts(states)));
        return tallies;
    }

    private static Counts counts(Map<FeedbackState, Integer> counts) {
        return new Counts(
                counts.getOrDefault(FeedbackState.READY, 0),
                counts.getOrDefault(FeedbackState.DELIVERED, 0),
                counts.getOrDefault(FeedbackState.UNCONFIRMED, 0),
                counts.getOrDefault(FeedbackState.WITHHELD, 0),
                counts.getOrDefault(FeedbackState.REJECTED, 0),
                counts.getOrDefault(FeedbackState.REPLACED, 0),
                counts.getOrDefault(FeedbackState.FAILED, 0));
    }
}
