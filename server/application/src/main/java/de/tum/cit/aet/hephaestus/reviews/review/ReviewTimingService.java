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

    /** The timing over the whole UTC days of {@code requested}. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewTimingDTO timing(long workspaceId, TimeRange requested) {
        var range = requested.utcDays();
        var snapshot = runtime.timing(
                workspaceId, range.from(), range.to(), clock.instant().minus(Duration.ofMinutes(LONG_WAIT_MINUTES)));
        var stages = snapshot.stages();
        var total = shares(snapshot.total(), stages.getOrDefault("TOTAL", EMPTY));
        var finished = shares(snapshot.finished(), stages.getOrDefault("FINISHED", EMPTY));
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
                snapshot.finishedAfterMerge(),
                snapshot.finishedAfterMergeStartedByMerge(),
                snapshot.feedbackWithheldAsMerged());
    }

    private static ReviewTimingStageDTO stage(Map<String, ReviewTimingStage> stages, String name) {
        var stage = stages.getOrDefault(name, EMPTY);
        return new ReviewTimingStageDTO(stage.count(), stage.medianSeconds(), stage.p90Seconds());
    }

    private static ShareBreakdown shares(@Nullable ReviewTimingSums sums, ReviewTimingStage measured) {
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
