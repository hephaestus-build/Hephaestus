package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Replicas can read the same page. Each worker claims its row under the item lock. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewOccasionPass {
    private final ReviewOccasionRepository repository;
    private final ItemEventTiming properties;
    private final Clock clock;
    private final ReviewStarts reviewStarts;
    private final ReviewDue driver;
    private final ReviewOccasionAttempts attempts;
    private final ItemEventReviewListener listener;
    private final WorkEvents work;
    private final PerOrganization<Progress> progress = new PerOrganization<>(Progress::new);

    /** Where the next pass of one organization goes on. */
    private static final class Progress {
        // Success removes a key from the queue. Skip only failed rows, then wrap after the last page.
        private volatile int dueOffset;
        private volatile Instant nextRetirement = Instant.MIN;
        private volatile Instant nextRecovery = Instant.MIN;
        /** Where the recovery goes on, when a pass had no time for the last page. */
        private volatile @Nullable Seen recovered;
    }

    private record Seen(Instant recordedAt, UUID id) {}

    @OrganizationJob
    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Each occasion carries the workspace that the worker binds before claiming it.")
    public void tick() {
        try {
            advance(clock.instant());
        } catch (RuntimeException failure) {
            attempts.failed(failure);
        }
    }

    @WorkspaceAgnostic("Each occasion carries the workspace that the worker binds before claiming it.")
    public void advance(Instant now) {
        var own = progress.current();
        boolean enabled = reviewStarts.enabled();
        long stop = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int limit = properties.sweepBatchSize();
        if (run(now, enabled, false, limit, stop)
                && !now.isBefore(own.nextRetirement)
                && run(now, enabled, true, limit, stop)) own.nextRetirement = now.plusSeconds(900);
        if (enabled) driver.requestPins(now, limit);
        if (!now.isBefore(own.nextRecovery)) recover(now, limit, stop);
    }

    /** Offers each event whose publication, or the publication of its version or its stop, never arrived. */
    public void recover(Instant now, int limit, long stop) {
        var own = progress.current();
        var seen = own.recovered;
        var from = seen == null ? new Seen(now.minus(properties.historyFor()), new UUID(0, 0)) : seen;
        while (true) {
            var page = work.page(from.recordedAt(), from.id(), now.minusSeconds(60), limit);
            var stored = repository.stored(page.stream().map(WorkEvents.Key::id).toArray(UUID[]::new)).stream()
                    .collect(Collectors.toMap(ReviewOccasionRepository.Stored::getId, Function.identity()));
            for (var key : page) {
                if (System.nanoTime() - stop >= 0) {
                    own.recovered = from;
                    return;
                }
                if (missed(key, stored.get(key.id())))
                    attempts.run(
                            key.workspaceId(),
                            key.id(),
                            () -> listener.recover(new ItemEventRecorded(key.workspaceId(), key.id(), key.itemId())));
                from = new Seen(key.recordedAt(), key.id());
            }
            if (page.size() < limit) {
                own.recovered = null;
                own.nextRecovery = now.plusSeconds(900);
                return;
            }
        }
    }

    private static boolean missed(WorkEvents.Key event, ReviewOccasionRepository.@Nullable Stored occasion) {
        if (occasion == null) return true;
        return occasion.getPending() && (event.stopped() || (event.pinned() && !occasion.getPinned()));
    }

    /**
     * @param retire also removes old decisions. The query reads each one that a review still names, so {@link #tick}
     *     asks for them less often, and only after a pass has worked through its due events.
     * @return whether the pass came to the end of the queue
     */
    public boolean run(Instant now, boolean enabled, boolean retire, int limit, long stop) {
        var own = progress.current();
        var expired = now.minus(properties.pendingLapseAfter());
        var retired = now.minus(properties.historyFor());
        var due = repository.claimDue(now, expired, retire ? retired : Instant.EPOCH, enabled, limit, own.dueOffset);
        int skipped = own.dueOffset;
        for (var key : due) {
            if (System.nanoTime() - stop >= 0) {
                own.dueOffset = skipped;
                return false;
            }
            if (!attempts.run(
                    key.getWorkspaceId(),
                    key.getId(),
                    () -> driver.run(
                            key.getWorkspaceId(),
                            key.getItemId(),
                            key.getId(),
                            now,
                            enabled,
                            retire ? retired : Instant.EPOCH))) skipped++;
        }
        boolean ended = due.size() < limit;
        own.dueOffset = ended ? 0 : skipped;
        return ended;
    }
}
