package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunProgressGauge {
    private final StoredGauges gauges;
    private final RunStatistics statistics;
    private final ReviewRepository reviews;
    private final Clock clock;

    @PostConstruct
    void register() {
        gauges.oldest(PracticeMetrics.REVIEW_RUN_AGE, this::oldestSeconds)
                .gauge(
                        PracticeMetrics.REVIEW_RUN_AGE,
                        "Seconds since the last progress or the expected wake of an active run",
                        Tags.empty(),
                        Long::doubleValue);
    }

    private long oldestSeconds() {
        var now = clock.instant();
        return reviews.unfinishedReviewWorkspaces().stream()
                .flatMap(workspace -> statistics.activeRuns(workspace).stream())
                .mapToLong(row -> RunStatistics.ageSeconds(row, now))
                .max()
                .orElse(0);
    }
}
