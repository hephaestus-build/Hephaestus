package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.ai.usage.run.model.ReviewCosts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import java.math.BigDecimal;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBatchCostEstimator {
    private final ReviewRepository reviews;
    private final ReviewCosts costs;
    private final ReviewBatchProperties properties;
    private final Clock clock;

    public @Nullable BigDecimal meanCostPerReviewUsd(long ws, String itemKind) {
        var completed = reviews.findCompletedSince(ws, itemKind, clock.instant().minus(properties.costHistoryWindow()));
        return costs.meanReviewCost(ws, completed);
    }

    public @Nullable BigDecimal estimateTotalUsd(long ws, String itemKind, int count) {
        var mean = meanCostPerReviewUsd(ws, itemKind);
        return mean == null ? null : mean.multiply(BigDecimal.valueOf(count));
    }
}
