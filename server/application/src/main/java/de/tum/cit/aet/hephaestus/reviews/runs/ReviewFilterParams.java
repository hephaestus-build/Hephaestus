package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.web.TimeWindow;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewFilterParams(
        @Nullable List<ReviewStatus> status,
        @Nullable ReviewKind kind,
        @Nullable UUID reviewId,
        @Nullable Long itemId,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable Instant from,
        @Nullable Instant to,
        @Nullable ReviewListSort sort,
        @Nullable ReviewQueueState queueState) {
    public ReviewFilterParams validated() {
        new TimeWindow(from, to);
        return this;
    }
}
