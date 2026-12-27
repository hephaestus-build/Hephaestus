package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.work.api.ItemEventOffered;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Runs inside the completion job's lock. Each item has its own transaction and owner. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewOccasionPass {
    private final ItemEventService events;
    private final ReviewOccasionRepository repository;
    private final ItemEventTiming properties;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;
    private final ReviewStarts reviewStarts;
    private final ReviewWakes wakes;
    private final ReviewOccasionAttempts attempts;
    private final ItemIndexService items;
    private final ReviewOccasions occasions;
    private final ItemEventReviewListener listener;
    private final WorkEvents work;
    // Success removes a key from the queue. Skip only failed rows, then wrap after the last page.
    private volatile int dueOffset;
    private volatile Instant nextRetirement = Instant.MIN;
    private volatile Instant nextRecovery = Instant.MIN;
    /** Where the recovery goes on, when a pass had no time for the last page. */
    private volatile @Nullable Seen recovered;

    private record Seen(Instant occurredAt, UUID id) {}

    public void tick() {
        Instant now = clock.instant();
        boolean enabled = reviewStarts.enabled();
        long stop = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int limit = properties.sweepBatchSize();
        if (run(now, enabled, false, limit, stop)
                && !now.isBefore(nextRetirement)
                && run(now, enabled, true, limit, stop)) nextRetirement = now.plusSeconds(900);
        wakes.retry(now, limit);
        if (!now.isBefore(nextRecovery)) recover(now, limit, stop);
    }

    /** Offers each event whose publication, or the publication of its version or its stop, never arrived. */
    void recover(Instant now, int limit, long stop) {
        var from = recovered == null ? new Seen(now.minus(properties.historyFor()), new UUID(0, 0)) : recovered;
        while (true) {
            var page = work.page(from.occurredAt(), from.id(), now.minusSeconds(60), limit);
            var stored = repository.stored(page.stream().map(WorkEvents.Key::id).toArray(UUID[]::new)).stream()
                    .collect(Collectors.toMap(ReviewOccasionRepository.Stored::getId, Function.identity()));
            for (var key : page) {
                if (System.nanoTime() - stop >= 0) {
                    recovered = from;
                    return;
                }
                if (missed(key, stored.get(key.id())))
                    attempts.run(
                            key.workspaceId(),
                            key.id(),
                            () -> listener.recover(new ItemEventRecorded(key.workspaceId(), key.id(), key.itemId())));
                from = new Seen(key.occurredAt(), key.id());
            }
            if (page.size() < limit) {
                recovered = null;
                nextRecovery = now.plusSeconds(900);
                return;
            }
        }
    }

    private static boolean missed(WorkEvents.Key event, ReviewOccasionRepository.@Nullable Stored occasion) {
        if (occasion == null) return true;
        return occasion.getPending() && (event.stopped() || (event.pinned() && !occasion.getPinned()));
    }

    public void advance(Instant instant) {
        boolean enabled = reviewStarts.enabled();
        if (enabled) events.requestPins(instant, Integer.MAX_VALUE);
        run(
                instant,
                enabled,
                true,
                Integer.MAX_VALUE,
                System.nanoTime() + Duration.ofSeconds(30).toNanos());
        wakes.retry(instant, Integer.MAX_VALUE);
    }

    /**
     * @param retire also removes old decisions. The query reads each one that a review still names, so {@link #tick}
     *     asks for them less often, and only after a pass has worked through its due events.
     * @return whether the pass came to the end of the queue
     */
    boolean run(Instant now, boolean enabled, boolean retire, int limit, long stop) {
        var expired = now.minus(properties.pendingLapseAfter());
        var retired = now.minus(properties.historyFor());
        var due = repository.claimDue(now, expired, retire ? retired : Instant.EPOCH, enabled, limit, dueOffset);
        int skipped = dueOffset;
        for (var key : due) {
            if (System.nanoTime() - stop >= 0) {
                dueOffset = skipped;
                return false;
            }
            if (!attempts.run(key.getWorkspaceId(), key.getId(), () -> process(key, now, expired, retired, enabled)))
                skipped++;
        }
        boolean ended = due.size() < limit;
        dueOffset = ended ? 0 : skipped;
        return ended;
    }

    private void process(
            ReviewOccasionRepository.DueEvent key, Instant now, Instant expired, Instant retired, boolean enabled) {
        long ws = key.getWorkspaceId();
        long item = key.getItemId();
        var id = key.getId();
        var kind = items.lockIfPresent(ws, item).orElse(null);
        if (kind == null) return;
        var row = occasions.lockDue(ws, item, id).orElse(null);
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
            occasions.postponeWindow(ws, item, kind, id, now);
        } else {
            repository.attempted(ws, id, now, now.plus(properties.pendingRetryAfter()));
        }
        if (clock instanceof ControlledClock) listener.offer(new ItemEventRecorded(ws, id, item));
        else publisher.publishEvent(new ItemEventOffered(ws, id, item));
    }
}
