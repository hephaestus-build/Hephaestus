package de.tum.cit.aet.hephaestus.reviews.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchSpend;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository.ScheduledSetup;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewCadence;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Starts the scheduled reviews of every review setup with a cadence (ADR 0167 decision 9), behind a switch that is off
 * by default. Until the cutover, today's recurring check stays the dispatcher of scheduled scans.
 *
 * <p>A setup is due at {@code created_at + k × interval} for {@code k >= 1}; only its latest due time runs, so a
 * pause leaves no backlog. A due time reviews every repository in the review scope, each with its own key, so two
 * ticks or two servers make one review of a repository per due time. The reviews of one due time share the setup's
 * budget, as the reviews of one batch share its budget. A workspace runs one scan at a time: a scan that is under way
 * ends the workspace's turn, and the next tick asks again with the same key.
 */
@Component
@ConditionalOnServerRole
// Off unless both are set: the switch is off by default, and reviews need the agent runtime.
@ConditionalOnBooleanProperty({RuntimeRole.AGENT_ENABLED_PROPERTY, SetupReviewScheduler.ENABLED_PROPERTY})
@RequiredArgsConstructor
@WorkspaceAgnostic("Scheduled setups are started for every workspace on the instance")
public class SetupReviewScheduler {
    public static final String ENABLED_PROPERTY = "hephaestus.practice-review.setup-schedule.enabled";
    private static final Logger log = LoggerFactory.getLogger(SetupReviewScheduler.class);

    /** Under the lock's ten minutes; past it the next tick picks up what is still due, as for the recurring check. */
    private static final Duration TICK_BUDGET = Duration.ofMinutes(5);

    private final ReviewSetupRepository setups;
    private final SetupReviewRequests requests;
    private final ReviewRepository reviews;
    private final ReviewBatchScopeQuery scope;
    private final ReviewBatchSpend spend;
    private final ReviewBatchProperties properties;
    private final Clock clock;
    private final ScanScopes scanScopes;

    @Scheduled(fixedDelay = 5, initialDelay = 4, timeUnit = TimeUnit.MINUTES)
    @SchedulerLock(name = "review-setup-scheduler", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void tick() {
        run(clock.instant());
    }

    /** One pass over every scheduled setup at {@code now}. */
    public void run(Instant now) {
        var deadline = clock.instant().plus(TICK_BUDGET);
        Set<Long> turnEnded = new HashSet<>();
        for (var setup : setups.findScheduled(scanScopes.values())) {
            if (!clock.instant().isBefore(deadline)) return;
            if (turnEnded.contains(setup.workspaceId())) continue;
            var dueAt = dueAt(setup.createdAt(), setup.cadence(), now);
            if (dueAt.isEmpty()) continue;
            try {
                if (!runDue(setup, dueAt.orElseThrow(), deadline)) turnEnded.add(setup.workspaceId());
            } catch (RuntimeException failure) {
                log.warn("Could not start the scheduled reviews of setup {}", setup.id(), failure);
            }
        }
    }

    /**
     * The latest due time of a setup at {@code now}, or empty before its first one interval after its creation. It is
     * truncated to the microseconds that PostgreSQL stores, so every tick names the same key.
     */
    static Optional<Instant> dueAt(Instant createdAt, ReviewCadence cadence, Instant now) {
        var interval = cadence.interval();
        long periods = Duration.between(createdAt, now).dividedBy(interval);
        if (periods < 1) return Optional.empty();
        return Optional.of(createdAt.plus(interval.multipliedBy(periods)).truncatedTo(ChronoUnit.MICROS));
    }

    /** @return false when the workspace's turn ends: a scan is under way, or the workspace takes no review now */
    private boolean runDue(ScheduledSetup setup, Instant dueAt, Instant deadline) {
        long ws = setup.workspaceId();
        if (reviews.existsByWorkspaceIdAndKindAndStatusIn(
                ws, ReviewKind.SCAN, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING))) return false;
        var selected = scope.select(ws, setup.itemKind(), null, null, properties.maxItems() + 1);
        if (selected.size() > properties.maxItems()) {
            // As the recurring check refuses a scope that is too large, rather than review only part of it.
            log.info(
                    "Setup {} schedules no review: the review scope is larger than {} items",
                    setup.id(),
                    properties.maxItems());
            return true;
        }
        Map<Long, UUID> keys = selected.stream()
                .collect(Collectors.toMap(
                        repository -> repository,
                        repository -> SetupReviewRequest.scheduleKey(setup.id(), dueAt, repository),
                        (a, b) -> a,
                        LinkedHashMap::new));
        if (keys.isEmpty()) return true;
        var started = reviews.findByRequestKeys(ws, keys.values()).stream()
                .collect(Collectors.toMap(
                        ReviewRepository.KeyedReview::getRequestKey, ReviewRepository.KeyedReview::getId));
        // Every scheduled review of the setup since the due time shares the budget, also one whose repository has left
        // the scope since. An unpriced attempt leaves the share unknown: the due time waits until it has a price.
        var remaining = spend.remaining(ws, setup.budgetUsd(), reviews.findScheduledIdsSince(ws, setup.id(), dueAt));
        var cap = remaining.remainingUsd();
        if (remaining.exhausted() || cap == null) return true;
        for (var repository : keys.entrySet()) {
            // Also between repositories: a scope of failing repositories must not hold the lock past its ten minutes.
            if (!clock.instant().isBefore(deadline)) return true;
            if (started.containsKey(repository.getValue())) continue;
            try {
                requests.request(
                        new SetupReviewRequest(
                                ws,
                                setup.id(),
                                new ReviewedItem.RepositoryCommit(repository.getKey(), null, null),
                                ReviewOrigin.SCHEDULE,
                                repository.getValue(),
                                null),
                        cap);
                // One scan at a time: the next repository waits for this one.
                return false;
            } catch (ReviewRequestRejected refusal) {
                switch (refusal.reason()) {
                    case SCAN_ACTIVE, WORKSPACE_INACTIVE, BUDGET_UNAVAILABLE, MODEL_UNAVAILABLE -> {
                        return false;
                    }
                    case SETUP_UNAVAILABLE, SETUP_UNSUPPORTED -> {
                        log.debug("Setup {} schedules no review: {}", setup.id(), refusal.reason());
                        return true;
                    }
                    default ->
                        log.debug(
                                "Setup {} skips repository item {} at {}: {}",
                                setup.id(),
                                repository.getKey(),
                                dueAt,
                                refusal.reason());
                }
            } catch (RuntimeException failure) {
                // As a batch does with one item: the repository's failure does not hold up the others.
                log.warn(
                        "Setup {} could not ask for a review of repository item {} at {}",
                        setup.id(),
                        repository.getKey(),
                        dueAt,
                        failure);
            }
        }
        return true;
    }
}
