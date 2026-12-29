package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Hour;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Verdict;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class ReviewFlowTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");

    private ReviewFlowDTO snapshot(long arrived, long finished, long removed, long waiting, long timeouts) {
        var pace = LongStream.rangeClosed(1, 6)
                .mapToObj(i -> new Hour(
                        NOW.minusSeconds((7 - i) * 3600),
                        arrived,
                        finished,
                        0L,
                        removed,
                        waiting + (6 - i) * (finished + removed - arrived),
                        i == 6 ? timeouts : 0L,
                        0L))
                .toList();
        return new ReviewFlow(pace, List.of(), List.of(), List.of(), List.of())
                .describe(NOW, NOW.minusSeconds(7200), waiting, 0, 0, start -> finished > 0, Map.of());
    }

    @Test
    void hiddenRunningReviewsKeepTheQueueActiveWithoutATimedPreview() {
        var flow = new ReviewFlow(snapshot(0, 0, 0, 0, 0).pace(), List.of(), List.of(), List.of(), List.of());
        assertThat(flow.describe(NOW, null, 0, 1, 0, start -> false, Map.of()).verdict())
                .isEqualTo(Verdict.ACTIVE);
    }

    @Test
    void aPrivateFinishPreventsAStallWithoutAppearingOnTheHourlyChart() {
        var flow = new ReviewFlow(snapshot(0, 0, 0, 1, 0).pace(), List.of(), List.of(), List.of(), List.of());
        var result = flow.describe(NOW, NOW.minusSeconds(7200), 1, 0, 0, start -> true, Map.of());
        assertThat(result.verdict()).isEqualTo(Verdict.ACTIVE);
        assertThat(result.pace()).allMatch(hour -> hour.finished() == 0);
    }

    @Test
    void distinguishesGrowthFromAnOldQueueThatIsClearing() {
        assertThat(snapshot(0, 0, 0, 0, 0).verdict()).isEqualTo(Verdict.IDLE);
        assertThat(snapshot(10, 10, 0, 6, 0).verdict()).isEqualTo(Verdict.KEEPING_UP);
        assertThat(snapshot(12, 10, 0, 24, 0).verdict()).isEqualTo(Verdict.FALLING_BEHIND);
        assertThat(snapshot(1, 0, 0, 20, 0).verdict()).isEqualTo(Verdict.STALLED);
        var falling = snapshot(2, 12, 0, 40, 0);
        assertThat(falling.verdict()).isEqualTo(Verdict.RECOVERING);
        assertThat(falling.drainSeconds()).isEqualTo(14400L);
    }

    @Test
    void suppressesAnEstimateForCancellationsFewSamplesOrRepeatedTimeouts() {
        assertThat(snapshot(2, 12, 1, 40, 0).drainSeconds()).isNull();
        assertThat(snapshot(1, 3, 0, 20, 0).drainSeconds()).isNull();
        var recovering = snapshot(2, 12, 0, 40, 4);
        assertThat(recovering.verdict()).isEqualTo(Verdict.RECOVERING);
        assertThat(recovering.drainSeconds()).isNull();
    }
}
