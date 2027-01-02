package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record CheckQueryFilter(
        @Nullable UUID reviewId,
        @Nullable Long itemId,
        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable Long developerId,
        @Nullable List<CheckOutcome> outcomes,
        @Nullable List<Severity> severities,
        @Nullable Currentness currentness,
        @Nullable Boolean markedIncorrect,
        @Nullable Boolean accepted,
        @Nullable Instant from,
        @Nullable Instant to,
        boolean staff) {
    public static final CheckQueryFilter ALL =
            new CheckQueryFilter(null, null, null, null, null, null, null, null, null, null, null, null, null);

    /** A filter for a person's own route. {@link #forStaff} gives the one for a staff route. */
    public CheckQueryFilter(
            @Nullable UUID reviewId,
            @Nullable Long itemId,
            @Nullable String itemKind,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable Long developerId,
            @Nullable List<CheckOutcome> outcomes,
            @Nullable List<Severity> severities,
            @Nullable Currentness currentness,
            @Nullable Boolean markedIncorrect,
            @Nullable Boolean accepted,
            @Nullable Instant from,
            @Nullable Instant to) {
        this(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                developerId,
                outcomes,
                severities,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to,
                false);
    }

    /** This filter over the checks that staff read. */
    public CheckQueryFilter forStaff() {
        return new CheckQueryFilter(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                developerId,
                outcomes,
                severities,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to,
                true);
    }
}
