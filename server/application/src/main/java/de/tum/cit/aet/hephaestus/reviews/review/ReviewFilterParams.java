package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.web.TimeWindow;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.validation.constraints.Size;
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
        @Nullable ReviewQueueState queueState,
        @Size(max = 64) @Nullable String itemKind) {
    public ReviewFilterParams validated() {
        new TimeWindow(from, to);
        if (itemKind != null) new ItemKind(itemKind);
        return this;
    }
}
