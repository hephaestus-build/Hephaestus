package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimeSharesDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimeSharesUnavailable;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingStageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSums;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewTimingService {

    static final int LONG_WAIT_MINUTES = 10;
    private static final ReviewTimingStage EMPTY = new ReviewTimingStage(0, 0, 0, null, null);

    private final ReviewRuntimeQuery runtime;
    private final Clock clock;

    /** The timing over the whole UTC days of {@code requested}, floored (ADR 0125 decision 14). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewTimingDTO timing(long workspaceId, TimeRange requested) {
        var range = requested.utcDays();
        var snapshot = runtime.timing(
                workspaceId, range.from(), range.to(), clock.instant().minus(Duration.ofMinutes(LONG_WAIT_MINUTES)));
        var stages = snapshot.stages();
        var total = shares(snapshot.total(), stages.getOrDefault("TOTAL", EMPTY));
        var finished = shares(snapshot.finished(), stages.getOrDefault("FINISHED", EMPTY));
        // Keep only the comment breakdown when showing both splits would expose a difference from too few reviews.
        if (total.values() != null
                && finished.values() != null
                && ReviewFloor.withholds(snapshot.differingShareReviews())) {
            finished = new ShareBreakdown(null, ReviewTimeSharesUnavailable.WITHHELD);
        }
        long afterMerge = snapshot.finishedAfterMerge();
        long startedByMerge = snapshot.finishedAfterMergeStartedByMerge();
        boolean withheldMergeCounts = ReviewFloor.withholds(afterMerge)
                || ReviewFloor.withholds(startedByMerge)
                || ReviewFloor.withholds(afterMerge - startedByMerge)
                || ReviewFloor.withholds(snapshot.smallestMergeRemainder());
        return new ReviewTimingDTO(
                range.from(),
                range.to(),
                stage(stages, "ASKED"),
                stage(stages, "QUEUE"),
                stage(stages, "PREPARATION"),
                stage(stages, "MODEL"),
                stage(stages, "POSTED"),
                stage(stages, "TOTAL"),
                total.values(),
                total.unavailable(),
                stage(stages, "FINISHED"),
                finished.values(),
                finished.unavailable(),
                stage(stages, "READ"),
                snapshot.waitingLong(),
                withheldMergeCounts ? null : afterMerge,
                withheldMergeCounts ? null : startedByMerge,
                shown(snapshot.feedbackWithheldAsMerged(), snapshot.feedbackWithheldAsMergedReviews()));
    }

    private static ReviewTimingStageDTO stage(Map<String, ReviewTimingStage> stages, String name) {
        var stage = stages.getOrDefault(name, EMPTY);
        return withholdsStage(stage)
                ? new ReviewTimingStageDTO(null, null, null)
                : new ReviewTimingStageDTO(stage.count(), stage.medianSeconds(), stage.p90Seconds());
    }

    private static boolean withholdsStage(ReviewTimingStage stage) {
        // Withhold the containing stage so its count cannot be used to calculate the small remainder.
        return ReviewFloor.withholds(stage.reviews()) || ReviewFloor.withholds(stage.smallestRemainder());
    }

    private static @Nullable Long shown(long figure, long reviews) {
        return ReviewFloor.withholds(reviews) ? null : figure;
    }

    /**
     * The parts add up to one, so they show all or none: a part from too few reviews would be one minus the others.
     */
    private static ShareBreakdown shares(@Nullable ReviewTimingSums sums, ReviewTimingStage measured) {
        if (withholdsStage(measured) || (sums != null && ReviewFloor.withholds(sums.fewestReviews()))) {
            return new ShareBreakdown(null, ReviewTimeSharesUnavailable.WITHHELD);
        }
        if (sums == null) {
            return new ShareBreakdown(
                    null,
                    measured.count() == 0
                            ? ReviewTimeSharesUnavailable.NO_MEASURED_TIME
                            : ReviewTimeSharesUnavailable.RETRIED);
        }
        Double posted = sums.posted();
        double total = sums.asked()
                + sums.queue()
                + sums.preparation()
                + sums.model()
                + sums.runUnsplit()
                + (posted == null ? 0 : posted);
        if (total <= 0) {
            return new ShareBreakdown(null, ReviewTimeSharesUnavailable.NO_MEASURED_TIME);
        }
        return new ShareBreakdown(
                new ReviewTimeSharesDTO(
                        sums.asked() / total,
                        sums.queue() / total,
                        sums.preparation() / total,
                        sums.model() / total,
                        sums.runUnsplit() / total,
                        posted == null ? null : posted / total),
                null);
    }

    private record ShareBreakdown(
            @Nullable ReviewTimeSharesDTO values, @Nullable ReviewTimeSharesUnavailable unavailable) {}
}
