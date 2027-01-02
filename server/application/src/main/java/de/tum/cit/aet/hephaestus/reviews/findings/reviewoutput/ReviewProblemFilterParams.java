package de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckFilterParams;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewProblemFilterParams(
        @Nullable UUID reviewId,
        @Nullable Long itemId,
        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable List<CheckOutcome> outcome,
        @Nullable List<Severity> severity,
        @Nullable Currentness currentness,
        @Nullable Boolean markedIncorrect,
        @Nullable Boolean accepted,
        @Nullable Instant from,
        @Nullable Instant to,
        @Nullable UUID checkId,
        @Nullable String path,
        @Nullable Boolean openOnly,
        @Nullable ReviewListSort sort) {
    public CheckQueryFilter toCheckFilter() {
        return new ReviewCheckFilterParams(
                        reviewId,
                        itemId,
                        itemKind,
                        practiceSlug,
                        groupSlug,
                        outcome,
                        null,
                        currentness,
                        markedIncorrect,
                        accepted,
                        from,
                        to)
                .toFilter();
    }

    public ProblemQueryFilter toProblemFilter() {
        return new ProblemQueryFilter(
                checkId, path, severity, openOnly == null || openOnly, sort == null ? ReviewListSort.NEWEST : sort);
    }
}
