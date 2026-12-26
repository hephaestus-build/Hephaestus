package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.work.api.ItemEventOffered;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Runs inside the completion job's lock. Each item has its own transaction and owner. */
@Slf4j
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ReviewOccasionPass {
    private final ItemEventService events;
    private final ReviewOccasionRepository repository;
    private final ItemEventTiming properties;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;
    private final ReviewStarts reviewStarts;
    private final ReviewWakes wakes;
    private final ReviewRequestTransactions transactions;
    private final ItemIndexService items;
    private final OwnerScope owners;
    private final ItemEventReviewListener listener;
    private final MeterRegistry meters;
    // Success removes a key from the queue. Skip only failed rows, then wrap after the last page.
    private volatile int dueOffset;
    private volatile int recoveryOffset;
    private volatile Instant nextRecovery = Instant.MIN;

    public void tick() {
        Instant now = clock.instant();
        boolean enabled = reviewStarts.enabled();
        long stop = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        wakes.sample(enabled);
        int limit = properties.sweepBatchSize();
        run(now, enabled, limit, stop);
        wakes.retry(now, limit);
        if (!now.isBefore(nextRecovery) && System.nanoTime() - stop < 0) {
            nextRecovery = now.plusSeconds(900);
            recover(now, limit, stop);
        }
    }

    void recover(Instant now, int limit, long stop) {
        var missed =
                repository.missing(now.minusSeconds(60), now.minus(properties.historyFor()), limit, recoveryOffset);
        recoveryOffset = visit(
                missed,
                limit,
                recoveryOffset,
                stop,
                key -> listener.recover(new ItemEventRecorded(key.getWorkspaceId(), key.getId(), key.getItemId())));
    }

    public void advance(Instant instant) {
        boolean enabled = reviewStarts.enabled();
        if (enabled) events.requestPins(instant, Integer.MAX_VALUE);
        run(
                instant,
                enabled,
                Integer.MAX_VALUE,
                System.nanoTime() + Duration.ofSeconds(30).toNanos());
        wakes.retry(instant, Integer.MAX_VALUE);
    }

    void run(Instant now, boolean enabled, int limit, long stop) {
        var expired = now.minus(properties.pendingLapseAfter());
        var retired = now.minus(properties.historyFor());
        var due = repository.claimDue(now, expired, retired, enabled, limit, dueOffset);
        dueOffset = visit(due, limit, dueOffset, stop, key -> process(key, now, expired, retired, enabled));
    }

    private int visit(
            List<ReviewOccasionRepository.DueEvent> keys,
            int limit,
            int skipped,
            long stop,
            Consumer<ReviewOccasionRepository.DueEvent> operation) {
        for (var key : keys) {
            if (System.nanoTime() - stop >= 0) return skipped;
            try {
                transactions.run(() -> operation.accept(key));
            } catch (RuntimeException failure) {
                skipped++;
                meters.counter(PracticeMetrics.REVIEW_OCCASION_FAILURES).increment();
                log.warn(
                        "Could not check a review occasion, workspaceId={}, eventId={}, failure={}",
                        key.getWorkspaceId(),
                        key.getId(),
                        failure.getClass().getSimpleName());
            }
        }
        return keys.size() < limit ? 0 : skipped;
    }

    private void process(
            ReviewOccasionRepository.DueEvent key, Instant now, Instant expired, Instant retired, boolean enabled) {
        long ws = key.getWorkspaceId();
        long item = key.getItemId();
        var id = key.getId();
        var kind = items.lockIfPresent(ws, item).orElse(null);
        if (kind == null) return;
        owners.ofWorkspaceJob(ws);
        var row = repository.lockDue(ws, item, id).orElse(null);
        if (row == null) return;
        var state = ItemEventState.valueOf(row.getState());
        if (state.isTerminal()) {
            repository.retire(ws, id, retired);
            return;
        }
        var reason = row.getReason() == null ? null : ReviewRequestReason.valueOf(row.getReason());
        if (!row.getOccurredAt().isAfter(expired)) {
            var decision = (OccasionSettlement.Next.Decide) OccasionSettlement.next(
                            state, OccasionSettlement.Role.NEWEST, OccasionSettlement.Outcome.EXPIRED, reason)
                    .orElseThrow();
            repository.decide(
                    ws,
                    id,
                    new ReviewOccasionRepository.Decision(state, decision.state(), decision.reason(), now, null));
            return;
        }
        if (!enabled
                || row.getBusy()
                || (row.getRetryAt() != null && row.getRetryAt().isAfter(now))) return;
        if (reason == ReviewRequestReason.QUIET_WINDOW || reason == ReviewRequestReason.REVIEW_IN_PROGRESS) {
            repository.postponeWindow(ws, item, now.plus(properties.quietWindowFor(kind)));
        } else {
            repository.attempted(ws, id, now, now.plus(properties.pendingRetryAfter()));
        }
        if (clock instanceof ControlledClock) listener.offer(new ItemEventRecorded(ws, id, item));
        else publisher.publishEvent(new ItemEventOffered(ws, id, item));
    }
}
