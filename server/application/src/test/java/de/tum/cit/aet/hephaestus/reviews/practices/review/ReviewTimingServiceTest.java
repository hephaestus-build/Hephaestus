package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewTimeSharesUnavailable;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewTimingServiceTest extends BaseUnitTest {
    private final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    private final TimeRange range = new TimeRange(now.minus(Duration.ofDays(1)), now);
    private final ReviewRuntimeQuery runtime = mock(ReviewRuntimeQuery.class);
    private final ReviewTimingService service = new ReviewTimingService(runtime, Clock.fixed(now, ZoneOffset.UTC));

    @Test
    void shouldPreserveEachPopulationAndTheUnsplitRuntimeShare() {
        when(runtime.timing(1, range.from(), range.to(), now.minusSeconds(600)))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of(
                                "TOTAL",
                                new ReviewTimingStage(5, 5, 0, 100.0, 100.0),
                                "FINISHED",
                                new ReviewTimingStage(6, 5, 0, 200.0, 300.0)),
                        new ReviewTimingSums(10, 20, 30, 20, 0, 20.0, 5),
                        new ReviewTimingSums(20, 20, 60, 80, 20, null, 5),
                        5,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0));
        var result = service.timing(1, range);
        var publicShares = result.totalShares();
        var finishedShares = result.finishedShares();
        assertThat(publicShares).isNotNull();
        assertThat(finishedShares).isNotNull();
        assertThat(result.total().count()).isEqualTo(5);
        assertThat(result.finished().count()).isEqualTo(6);
        assertThat(publicShares.posted()).isEqualTo(0.2);
        assertThat(finishedShares.posted()).isNull();
        assertThat(finishedShares.runUnsplit()).isEqualTo(0.1);
    }

    @Test
    void shouldKeepUnknownDurationsAndZeroDurationSharesNull() {
        when(runtime.timing(1, range.from(), range.to(), now.minusSeconds(600)))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of(), new ReviewTimingSums(0, 0, 0, 0, 0, null, 0), null, 0, 0, 0, 0, 0, 0, 0));
        var result = service.timing(1, range);
        assertThat(result.asked().count()).isZero();
        assertThat(result.asked().medianSeconds()).isNull();
        assertThat(result.asked().p90Seconds()).isNull();
        assertThat(result.totalShares()).isNull();
        assertThat(result.finishedShares()).isNull();
        assertThat(result.totalSharesUnavailable()).isEqualTo(ReviewTimeSharesUnavailable.NO_MEASURED_TIME);
        assertThat(result.finishedSharesUnavailable()).isEqualTo(ReviewTimeSharesUnavailable.NO_MEASURED_TIME);
    }

    @Test
    void shouldWithholdBothShareBreakdownsWhenAComponentIsWithheld() {
        when(runtime.timing(1, range.from(), range.to(), now.minusSeconds(600)))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of(
                                "TOTAL",
                                new ReviewTimingStage(9, 9, 0, 100.0, 100.0),
                                "FINISHED",
                                new ReviewTimingStage(9, 9, 0, 100.0, 100.0)),
                        new ReviewTimingSums(10, 20, 30, 40, 0, 10.0, 4),
                        new ReviewTimingSums(10, 20, 30, 40, 0, null, 4),
                        0,
                        1,
                        0,
                        0,
                        0,
                        0,
                        0));
        var result = service.timing(1, range);
        assertThat(result.total().count()).isEqualTo(9);
        assertThat(result.totalShares()).isNull();
        assertThat(result.finished().count()).isEqualTo(9);
        assertThat(result.finishedShares()).isNull();
        assertThat(result.totalSharesUnavailable()).isEqualTo(ReviewTimeSharesUnavailable.WITHHELD);
        assertThat(result.finishedSharesUnavailable()).isEqualTo(ReviewTimeSharesUnavailable.WITHHELD);
        assertThat(result.waitingLong()).isOne();
    }

    @Test
    void shouldGiveTheRetryReasonWhenMeasuredReviewsLostTheirBreakdown() {
        when(runtime.timing(1, range.from(), range.to(), now.minusSeconds(600)))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of("FINISHED", new ReviewTimingStage(5, 5, 0, 200.0, 300.0)),
                        null,
                        null,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0));

        var result = service.timing(1, range);

        assertThat(result.finished().count()).isEqualTo(5);
        assertThat(result.finishedShares()).isNull();
        assertThat(result.finishedSharesUnavailable()).isEqualTo(ReviewTimeSharesUnavailable.RETRIED);
    }

    @ParameterizedTest
    @ValueSource(longs = {4, 5})
    void shouldWithholdTheMergeTotalWhenAComponentIsWithheld(long startedByMerge) {
        when(runtime.timing(1, range.from(), range.to(), now.minusSeconds(600)))
                .thenReturn(new ReviewTimingSnapshot(Map.of(), null, null, 0, 0, 9, startedByMerge, 0, 0, 0));

        var result = service.timing(1, range);

        assertThat(result.finishedAfterMerge()).isNull();
        assertThat(result.finishedAfterMergeStartedByMerge()).isNull();
    }
}
