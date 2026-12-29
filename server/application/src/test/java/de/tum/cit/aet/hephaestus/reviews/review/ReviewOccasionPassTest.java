package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class ReviewOccasionPassTest {

    @Test
    void shouldOfferAllDueItemEventsWhenTheClockAdvances() {
        var repository = mock(ReviewOccasionRepository.class);
        var occasions = mock(ReviewOccasions.class);
        var publisher = mock(ApplicationEventPublisher.class);
        var clock = new ControlledClock(Instant.EPOCH);
        var properties = new ItemEventLedgerProperties(
                Duration.ofHours(1),
                Duration.ofDays(7),
                1,
                Duration.ofDays(30),
                Duration.ofMinutes(2),
                Duration.ofMinutes(10),
                Duration.ofMinutes(30),
                Duration.ofMinutes(60));
        var items = mock(ItemIndexService.class);
        var listener =
                new ItemEventReviewListener(mock(OwnerScope.class), occasions, items, repository, publisher, clock);
        var transactions = mock(ReviewRequestTransactions.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(transactions)
                .run(any());
        var reaper = new ReviewOccasionPass(
                mock(ItemEventService.class),
                repository,
                properties,
                publisher,
                clock,
                new ReviewStarts(true),
                mock(ReviewWakes.class),
                new ReviewOccasionAttempts(transactions, new SimpleMeterRegistry()),
                items,
                occasions,
                listener,
                mock(WorkEvents.class));
        Instant now = clock.instant().plus(Duration.ofHours(2));
        var first = event();
        var second = event();
        when(repository.claimDue(
                        now,
                        now.minus(properties.pendingLapseAfter()),
                        now.minus(properties.retainFor()),
                        true,
                        Integer.MAX_VALUE,
                        0))
                .thenReturn(List.of(first, second));
        when(items.lockIfPresent(1L, 2L)).thenReturn(Optional.of(new ItemKind("scm.pull_request")));
        var pending = mock(ReviewOccasionRepository.DueRow.class);
        when(pending.getState()).thenReturn("RECORDED");
        when(pending.getOccurredAt()).thenReturn(Instant.EPOCH);
        for (var event : List.of(first, second))
            when(occasions.lockDue(1L, 2L, event.getId())).thenReturn(Optional.of(pending));
        when(repository.offer(eq(1L), eq(2L), any(), any(), eq(now))).thenReturn(1);

        clock.set(now);
        reaper.advance(now);

        for (var event : List.of(first, second))
            verify(repository).attempted(event.getWorkspaceId(), event.getId(), now, now.plus(Duration.ofHours(1)));
        var wakes = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(2)).publishEvent(wakes.capture());
        assertThat(wakes.getAllValues())
                .extracting(wake -> ((ReviewWakeEvent) wake).eventId())
                .containsExactly(first.getId(), second.getId());
    }

    @Test
    void shouldPassAFullBatchOfFailuresAndContinueAfterAFailureInTheNextBatch() {
        var repository = mock(ReviewOccasionRepository.class);
        var occasions = mock(ReviewOccasions.class);
        var properties = mock(ItemEventLedgerProperties.class);
        when(properties.pendingLapseAfter()).thenReturn(Duration.ofDays(7));
        when(properties.historyFor()).thenReturn(Duration.ofDays(30));
        when(properties.pendingRetryAfter()).thenReturn(Duration.ofHours(1));
        var transactions = mock(ReviewRequestTransactions.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(transactions)
                .run(any());
        var items = mock(ItemIndexService.class);
        when(items.lockIfPresent(1L, 2L)).thenReturn(Optional.of(new ItemKind("scm.pull_request")));
        var meters = new SimpleMeterRegistry();
        var listener = mock(ItemEventReviewListener.class);
        var now = Instant.EPOCH;
        var pass = new ReviewOccasionPass(
                mock(ItemEventService.class),
                repository,
                properties,
                mock(ApplicationEventPublisher.class),
                new ControlledClock(now),
                new ReviewStarts(true),
                mock(ReviewWakes.class),
                new ReviewOccasionAttempts(transactions, meters),
                items,
                occasions,
                listener,
                mock(WorkEvents.class));
        var broken = List.of(event(), event(), event(), event());
        for (var key : broken) when(occasions.lockDue(1L, 2L, key.getId())).thenThrow(new IllegalStateException());
        var expired = event();
        var ready = event();
        var cutoff = now.minus(Duration.ofDays(7));
        var retained = now.minus(Duration.ofDays(30));
        when(repository.claimDue(now, cutoff, retained, true, 3, 0)).thenReturn(broken.subList(0, 3));
        when(repository.claimDue(now, cutoff, retained, true, 3, 3))
                .thenReturn(List.of(broken.getLast(), ready, expired));
        var first = mock(ReviewOccasionRepository.DueRow.class);
        when(first.getState()).thenReturn("RECORDED");
        when(first.getOccurredAt()).thenReturn(now);
        var last = mock(ReviewOccasionRepository.DueRow.class);
        when(last.getState()).thenReturn("WAITING");
        when(last.getOccurredAt()).thenReturn(cutoff);
        when(occasions.lockDue(1L, 2L, ready.getId())).thenReturn(Optional.of(first));
        when(occasions.lockDue(1L, 2L, expired.getId())).thenReturn(Optional.of(last));
        long stop = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        pass.run(now, true, true, 3, stop);
        pass.run(now, true, true, 3, stop);
        verify(listener).offer(new ItemEventRecorded(1L, ready.getId(), 2L));
        verify(repository).decide(eq(1L), eq(expired.getId()), any());
        assertThat(meters.get(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(4);
    }

    @Test
    void shouldLookForOldDecisionsUntilNoneIsLeftWhenNoEventIsDueAnyMore() {
        var repository = mock(ReviewOccasionRepository.class);
        var properties = mock(ItemEventLedgerProperties.class);
        when(properties.pendingLapseAfter()).thenReturn(Duration.ofDays(7));
        when(properties.historyFor()).thenReturn(Duration.ofDays(30));
        when(properties.sweepBatchSize()).thenReturn(1);
        var now = Instant.EPOCH;
        var pass = new ReviewOccasionPass(
                mock(ItemEventService.class),
                repository,
                properties,
                mock(ApplicationEventPublisher.class),
                new ControlledClock(now),
                new ReviewStarts(true),
                mock(ReviewWakes.class),
                new ReviewOccasionAttempts(mock(ReviewRequestTransactions.class), new SimpleMeterRegistry()),
                mock(ItemIndexService.class),
                mock(ReviewOccasions.class),
                mock(ItemEventReviewListener.class),
                mock(WorkEvents.class));
        var cutoff = now.minus(Duration.ofDays(7));
        var retained = now.minus(Duration.ofDays(30));
        var due = new ArrayDeque<>(List.of(event()));
        var old = new ArrayDeque<>(List.of(event(), event()));
        when(repository.claimDue(now, cutoff, Instant.EPOCH, true, 1, 0)).thenAnswer(call -> next(due));
        when(repository.claimDue(now, cutoff, retained, true, 1, 0)).thenAnswer(call -> next(old));

        pass.tick();
        assertThat(old).as("an event was due").hasSize(2);
        pass.tick();
        assertThat(old).hasSize(1);
        pass.tick();
        assertThat(old).as("the pass before found a full page").isEmpty();
        pass.tick();
        old.add(event());
        pass.tick();
        assertThat(old).as("the next look comes 15 minutes after none was left").hasSize(1);
    }

    private static List<ReviewOccasionRepository.DueEvent> next(Queue<ReviewOccasionRepository.DueEvent> keys) {
        var key = keys.poll();
        return key == null ? List.of() : List.of(key);
    }

    private record Key(UUID getId, long getWorkspaceId, long getItemId) implements ReviewOccasionRepository.DueEvent {}

    private static ReviewOccasionRepository.DueEvent event() {
        return new Key(UUID.randomUUID(), 1L, 2L);
    }
}
