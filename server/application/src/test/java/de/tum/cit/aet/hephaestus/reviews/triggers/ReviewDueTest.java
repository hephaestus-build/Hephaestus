package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewDueTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

    private final ReviewOccasionRepository occasions = mock(ReviewOccasionRepository.class);

    @Test
    void reportsOnlyTheFirstFiveApplicationCallSitesWithoutTheMessage() {
        var failure = new IllegalStateException("private work");
        failure.setStackTrace(IntStream.rangeClosed(0, 7)
                .mapToObj(index -> new StackTraceElement(
                        index == 0 ? "java.util.List" : ReviewDue.class.getName(), "run", "private work", index))
                .toArray(StackTraceElement[]::new));
        var site = ReviewDue.class.getName() + ".run:";
        assertThat(ReviewDue.applicationFrames(failure))
                .containsExactly(site + 1, site + 2, site + 3, site + 4, site + 5);
    }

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

    @Test
    void bothTheTimerAndPublicationClaimInTheItemsWorkspace() {
        var tx = mock(ReviewRequestTransactions.class);
        when(tx.write(any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(7L);
            return null;
        });
        new ReviewDue(
                        mock(),
                        occasions,
                        mock(),
                        mock(),
                        mock(),
                        tx,
                        mock(),
                        new ControlledClock(NOW),
                        mock(),
                        new ReviewStarts(true),
                        mock())
                .run(7, 8, UUID.randomUUID(), NOW, true, Instant.EPOCH);
        verify(tx).write(any());
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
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
