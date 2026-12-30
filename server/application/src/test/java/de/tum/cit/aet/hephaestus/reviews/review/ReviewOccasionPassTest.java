package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewOccasionPassTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private final ReviewOccasionRepository repository = mock(ReviewOccasionRepository.class);
    private final ItemEventTiming properties = mock(ItemEventTiming.class);
    private final ReviewDue driver = mock(ReviewDue.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewOccasionPass pass = new ReviewOccasionPass(
            mock(ItemEventService.class),
            repository,
            properties,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new ReviewStarts(true),
            driver,
            new ReviewOccasionAttempts(meters),
            mock(ItemEventReviewListener.class),
            mock(WorkEvents.class));

    ReviewOccasionPassTest() {
        when(properties.pendingLapseAfter()).thenReturn(Duration.ofDays(7));
        when(properties.historyFor()).thenReturn(Duration.ofDays(30));
        when(properties.sweepBatchSize()).thenReturn(2);
    }

    @Test
    void shouldPassAFullBatchOfFailuresAndContinueAfterAFailureInTheNextBatch() {
        var broken = List.of(event(), event(), event());
        var ready = event();
        for (var key : broken)
            doThrow(new IllegalStateException()).when(driver).run(1, 2, key.getId(), NOW, true, Instant.EPOCH);
        var cutoff = NOW.minus(Duration.ofDays(7));
        when(repository.claimDue(NOW, cutoff, Instant.EPOCH, true, 2, 0)).thenReturn(broken.subList(0, 2));
        when(repository.claimDue(NOW, cutoff, Instant.EPOCH, true, 2, 2)).thenReturn(List.of(broken.getLast(), ready));

        pass.tick();
        pass.tick();

        verify(driver).run(1, 2, ready.getId(), NOW, true, Instant.EPOCH);
        assertThat(meters.get(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(3);
    }

    @Test
    void shouldReportAFailedQueueReadWhenTheScheduledPassCannotStart() {
        when(repository.claimDue(any(), any(), any(), anyBoolean(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException());
        pass.tick();
        assertThat(meters.get(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    void shouldFinishAFullRetirementPageBeforeWaitingForTheNextInterval() {
        var cutoff = NOW.minus(Duration.ofDays(7));
        var retained = NOW.minus(Duration.ofDays(30));
        var old = event();
        when(repository.claimDue(NOW, cutoff, retained, true, 2, 0))
                .thenReturn(List.of(event(), event()))
                .thenReturn(List.of(old));
        pass.tick();
        pass.tick();
        pass.tick();
        verify(driver).run(1, 2, old.getId(), NOW, true, retained);
    }

    private record Key(UUID getId, long getWorkspaceId, long getItemId) implements ReviewOccasionRepository.DueEvent {}

    private static ReviewOccasionRepository.DueEvent event() {
        return new Key(UUID.randomUUID(), 1L, 2L);
    }
}
