package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Slf4j
public class ReviewWakes {
    private final OwnerScope owners;
    private final ReviewOccasionRepository occasions;
    private final ReviewOccasions decisions;
    private final ItemIndexService items;
    private final ReviewOccasionWorker worker;
    private final ReviewRequestTransactions transactions;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;
    private final StoredGauges gauges;
    private final ReviewStarts starts;

    @PostConstruct
    void register() {
        gauges.read(PracticeMetrics.REVIEW_WAKE_AGE, this::oldestSeconds)
                .gauge(
                        PracticeMetrics.REVIEW_WAKE_AGE,
                        "Seconds that the oldest unfinished request or overdue check has waited, or zero",
                        Tags.empty(),
                        Long::doubleValue);
    }

    /** With the agent off no pass offers a check, so nothing is late. */
    private long oldestSeconds() {
        if (!starts.enabled()) return 0L;
        return occasions
                .oldestWake()
                .map(at -> Math.max(0L, Duration.between(at, clock.instant()).toSeconds()))
                .orElse(0L);
    }

    @Transactional
    public void retry(Instant now, int batch) {
        occasions.due(now, batch).forEach(publisher::publishEvent);
    }

    @Async
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void run(ReviewWakeEvent wake) {
        long workspace = wake.workspaceId();
        var event = wake.eventId();
        try {
            boolean pending = transactions.write(() -> {
                owners.ofWorkspaceJob(workspace);
                return occasions.attemptWake(workspace, wake.itemId(), wake.wakeId(), clock.instant()) == 1;
            });
            if (!pending) return;
            if (event == null) worker.on(new ItemSourceObserved(workspace, wake.itemId()));
            else worker.on(new ItemEventRecorded(workspace, event, wake.itemId()));
            transactions.run(() -> {
                owners.ofWorkspaceJob(workspace);
                if (event == null) occasions.observed(workspace, wake.itemId(), wake.wakeId());
                else occasions.complete(workspace, event, wake.wakeId());
            });
        } catch (RuntimeException failure) {
            boolean unavailable = failure instanceof ItemCaptureException capture
                    && ItemCaptureException.consentRefusalIn(capture) == null;
            var retryAt = clock.instant().plus(Duration.ofMinutes(5));
            transactions.run(() -> {
                var kind = items.lockIfPresent(workspace, wake.itemId());
                owners.ofWorkspaceJob(workspace);
                // The retry reads the source for the whole window. Its other occasions must not ask for it earlier.
                if (occasions.failed(workspace, wake.itemId(), wake.wakeId(), retryAt, unavailable) == 1
                        && event != null)
                    kind.ifPresent(known -> decisions.postponeWindow(workspace, wake.itemId(), known, event, retryAt));
            });
            log.atWarn()
                    .addKeyValue("event.name", "practice_review.occasion_offer_failed")
                    .addKeyValue("workspace.id", workspace)
                    .addKeyValue("item.id", wake.itemId())
                    .addKeyValue("item.event.id", event)
                    .addKeyValue("error.type", failure.getClass().getName())
                    .log("The review occasion will be tried again");
        }
    }
}
