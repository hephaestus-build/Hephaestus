package de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.web.TimeWindow;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

public record ReviewCheckFilterParams(
        @Nullable UUID reviewId,
        @Positive @Nullable Long itemId,
        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable List<CheckOutcome> outcome,
        @Nullable List<Severity> severity,
        @Nullable Currentness currentness,
        @Nullable Boolean markedIncorrect,
        @Nullable Boolean accepted,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant from,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant to) {
    public CheckQueryFilter toFilter() {
        new TimeWindow(from, to);
        if (itemKind != null) new ItemKind(itemKind);
        return new CheckQueryFilter(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                // A staff read never selects a person (ADR 0125).
                null,
                outcome,
                severity,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to);
    }
}
