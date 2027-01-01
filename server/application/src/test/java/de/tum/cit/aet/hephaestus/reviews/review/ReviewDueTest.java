package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewDueTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

    private final ReviewOccasionRepository occasions = mock(ReviewOccasionRepository.class);

    /** The alert reads the maximum over all servers. */
    @Test
    void shouldReturnTheWaitToZeroOnAServerThatRunsNoPass() {
        var meters = new SimpleMeterRegistry();
        var gauges = gauges(meters, true);
        when(occasions.oldestWake()).thenReturn(Optional.of(NOW.minusSeconds(2000)));
        gauges.sample();
        assertThat(age(meters)).isEqualTo(2000);

        when(occasions.oldestWake()).thenReturn(Optional.empty());
        gauges.sample();
        assertThat(age(meters)).isZero();
    }

    @Test
    void shouldReportNoWaitWhenTheNextCheckIsLaterOrTheAgentIsOff() {
        var on = new SimpleMeterRegistry();
        when(occasions.oldestWake()).thenReturn(Optional.of(NOW.plusSeconds(60)));
        gauges(on, true).sample();
        assertThat(age(on)).isZero();

        var off = new SimpleMeterRegistry();
        when(occasions.oldestWake()).thenReturn(Optional.of(NOW.minusSeconds(2000)));
        gauges(off, false).sample();
        assertThat(age(off)).isZero();
    }

    private StoredGauges gauges(SimpleMeterRegistry meters, boolean agent) {
        var clock = new ControlledClock(NOW);
        var gauges = new StoredGauges(meters, clock, GaugeFixtures.organizations());
        new ReviewDue(
                        mock(OwnerScope.class),
                        occasions,
                        mock(ReviewOccasions.class),
                        mock(ItemIndexService.class),
                        mock(ReviewOccasionWorker.class),
                        mock(ReviewRequestTransactions.class),
                        mock(ItemEventTiming.class),
                        clock,
                        gauges,
                        new ReviewStarts(agent),
                        mock(ItemEventService.class))
                .register();
        return gauges;
    }

    private static double age(SimpleMeterRegistry meters) {
        return meters.get(PracticeMetrics.REVIEW_WAKE_AGE).gauge().value();
    }
}
