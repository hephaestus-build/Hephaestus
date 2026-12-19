package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ResultQueryFilter(
        @Nullable UUID reviewId,
        @Nullable Long itemId,
        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable Long developerId,
        @Nullable List<ResultOutcome> outcomes,
        @Nullable List<Severity> severities,
        @Nullable Currentness currentness,
        @Nullable Boolean markedIncorrect,
        @Nullable Boolean accepted,
        @Nullable Instant from,
        @Nullable Instant to,
        @Nullable TeamContent staffReader) {
    public static final ResultQueryFilter ALL =
            new ResultQueryFilter(null, null, null, null, null, null, null, null, null, null, null, null, null);

    /** A filter that reads no team's results, as a member's own route does. */
    public ResultQueryFilter(
            @Nullable UUID reviewId,
            @Nullable Long itemId,
            @Nullable String itemKind,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable Long developerId,
            @Nullable List<ResultOutcome> outcomes,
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
                null);
    }

    /** Scope this filter to ordinary staff reads. A reader with no teams still has an operational view. */
    public ResultQueryFilter forStaff(TeamContent content) {
        return new ResultQueryFilter(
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
                content);
    }
}
