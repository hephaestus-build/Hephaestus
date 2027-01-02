package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.runs.OccasionSettlement;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Slf4j
public class ReviewDue {
    private final OwnerScope owners;
    private final ReviewOccasionRepository occasions;
    private final ReviewOccasions decisions;
    private final ItemIndexService items;
    private final ReviewOccasionWorker worker;
    private final ReviewRequestTransactions transactions;
    private final ItemEventTiming properties;
    private final Clock clock;
    private final StoredGauges gauges;
    private final ReviewStarts starts;
    private final ItemEventService events;

    void requestPins(Instant now, int limit) {
        transactions.run(() -> {
            if (transactions.maintenanceBarrierLifted()) events.requestPins(now, limit);
        });
    }

    @PostConstruct
    void register() {
        gauges.oldest(PracticeMetrics.REVIEW_WAKE_AGE, this::oldestSeconds)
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

    /** Both the publication and the timer use the same claim. No source read holds the claim transaction open. */
    public void run(long workspace, long item, UUID id, Instant now, boolean enabled, Instant retired) {
        OrganizationJobs.workspace(workspace).run(() -> offer(workspace, item, id, now, enabled, retired));
    }

    private void offer(long workspace, long item, UUID id, Instant now, boolean enabled, Instant retired) {
        UUID token = UUID.randomUUID();
        var claim = transactions.write(() -> acquire(workspace, item, id, token, now, enabled, retired));
        if (claim == null) return;
        try {
            worker.on(new ItemEventRecorded(workspace, id, item), claim);
            transactions.run(() -> {
                if (decisions.owns(workspace, item, claim))
                    occasions.release(workspace, id, token, clock.instant().plus(properties.pendingRetryAfter()));
            });
        } catch (RuntimeException failure) {
            boolean unavailable = failure instanceof ItemCaptureException capture
                    && ItemCaptureException.consentRefusalIn(capture) == null;
            transactions.run(() -> {
                var kind = items.lockIfPresent(workspace, item);
                owners.ofWorkspaceJob(workspace);
                var failedAt = clock.instant();
                var retryAt = failedAt.plus(Duration.ofMinutes(5));
                if (occasions.failed(workspace, id, token, failedAt, retryAt, unavailable) == 1)
                    kind.ifPresent(known -> decisions.postponeWindow(workspace, item, known, id, retryAt));
            });
            log.atWarn()
                    .addKeyValue("event.name", "practice_review.occasion_offer_failed")
                    .addKeyValue("workspace.id", workspace)
                    .addKeyValue("item.id", item)
                    .addKeyValue("item.event.id", id)
                    .addKeyValue("error.type", failure.getClass().getName())
                    .addKeyValue("error.frames", applicationFrames(failure))
                    .log("The review occasion will be tried again");
        }
    }

    /** A provider or parser can put the work in its exception message. Log only the application call sites. */
    static List<String> applicationFrames(Throwable failure) {
        return Arrays.stream(failure.getStackTrace())
                .filter(frame -> frame.getClassName().startsWith("de.tum.cit.aet.hephaestus."))
                .limit(5)
                .map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber())
                .toList();
    }

    private ReviewRequest.@Nullable OccasionClaim acquire(
            long workspace, long item, UUID id, UUID token, Instant now, boolean enabled, Instant retired) {
        if (items.lockIfPresent(workspace, item).isEmpty()) return null;
        var row = decisions.lockDue(workspace, item, id).orElse(null);
        if (row == null) return null;
        var state = ItemEventState.valueOf(row.getState());
        if (state.isTerminal() && row.getRetryAt() == null) {
            occasions.retire(workspace, id, retired);
            return null;
        }
        if (!state.isTerminal()
                && !Objects.requireNonNull(row.getRecordedAt()).isAfter(now.minus(properties.pendingLapseAfter()))) {
            var reason = row.getReason() == null ? null : ReviewRequestReason.valueOf(row.getReason());
            var decision = (OccasionSettlement.Next.Decide) OccasionSettlement.next(
                            state, OccasionSettlement.Role.NEWEST, OccasionSettlement.Outcome.EXPIRED, reason)
                    .orElseThrow();
            decisions.decide(workspace, id, state, decision.state(), decision.reason());
        }
        return occasions.claim(workspace, item, id, token, now, enabled) == 1
                ? new ReviewRequest.OccasionClaim(id, token)
                : null;
    }
}
