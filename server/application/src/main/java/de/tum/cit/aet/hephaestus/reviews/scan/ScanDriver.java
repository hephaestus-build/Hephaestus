package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanReuse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// Product locks and indexes remain the final fence for serial scan work.
@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(name = RuntimeRole.AGENT_ENABLED_PROPERTY)
@RequiredArgsConstructor
public class ScanDriver {
    /** The scans that one tick loads at most. */
    private static final int LOADED_SCAN_LIMIT = 1000;

    /** The scans that one tick advances at most. A scan whose tool the provider paused does not count. */
    private static final int ADVANCED_SCAN_LIMIT = 20;

    private static final Set<ReviewJobStatus> ACTIVE = Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING);
    private final ReviewScanStore scans;
    private final ReviewScanReuse reuse;
    private final ReviewService reviews;
    private final ReviewStart starts;
    private final ScanService inventory;
    private final ScanBudget budget;
    private final ReviewQueue queue;
    private final ReviewJobRepository jobs;
    private final ReviewJobLifecycleService lifecycle;
    private final TransactionTemplate transactions;
    private final ScanProperties limits;
    private final Clock clock;

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    @SchedulerLock(name = "practice-scan-driver", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Enumerates bounded active scan identities; each mutation carries its workspace")
    public void tick() {
        boolean enumerated = false;
        int advanced = 0;
        for (var active : scans.active(LOADED_SCAN_LIMIT)) {
            if (advanced == ADVANCED_SCAN_LIMIT) break;
            ScanExecutionSnapshot candidate;
            try {
                candidate = load(active);
                boolean paused = toolPaused(candidate);
                if (!paused) advanced++;
                // The files of the scan can be listed only when the provider ends the pause. Another scan takes the
                // listing of this tick.
                if (paused && !candidate.inventoryRecorded() && !mustEnd(candidate)) continue;
            } catch (RuntimeException failure) {
                advanced++;
                log.atWarn()
                        .addKeyValue("event.name", "practice_review.scan_load_failed")
                        .addKeyValue("review.id", active.reviewId())
                        .addKeyValue(StructuredLogKeys.WORKSPACE_ID, active.workspaceId())
                        .addKeyValue("error.type", failure.getClass().getName())
                        .setCause(failure)
                        .log("Scan could not be loaded; a later tick tries again");
                continue;
            }
            if (candidate.itemRemoved() || candidate.status().isTerminal()) continue;
            if (!candidate.inventoryRecorded()) {
                if (enumerated) continue;
                enumerated = true;
            }
            try {
                if (!candidate.inventoryRecorded()) {
                    boolean started = Boolean.TRUE.equals(transactions.execute(status -> {
                        var state = scans.lock(
                                candidate.review().workspaceId(),
                                candidate.review().id());
                        if (state.inventoryRecorded() || state.status().isTerminal()) return false;
                        if (mustEnd(state)) {
                            advance(state);
                            return false;
                        }
                        return reviews.start(
                                state.review().workspaceId(), state.review().id());
                    }));
                    if (!started) continue;
                    var prepared = inventory.prepare(candidate.review());
                    transactions.executeWithoutResult(status -> {
                        var state = scans.lock(
                                candidate.review().workspaceId(),
                                candidate.review().id());
                        if (state.status().isTerminal()) return;
                        if (!mustEnd(state)) inventory.record(state.review(), prepared);
                    });
                }
                if (hasUnknownAttributionCancellation(candidate.review())) {
                    transactions.executeWithoutResult(status -> advance(scans.lock(
                            candidate.review().workspaceId(), candidate.review().id())));
                    continue;
                }
                // The board review switch comes before reuse and the budget: a refused scan takes no new result and
                // queues no
                // file. A file that the rule cancelled ends the scan even if the rule permits work now, as a refused
                // review never reruns by itself. A rule that cannot be read leaves the scan open for a later tick.
                boolean boardRefused;
                try {
                    boardRefused = jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                                    candidate.review().id(),
                                    candidate.review().workspaceId(),
                                    ReviewJobCancellationReason.BOARD_REVIEWS_OFF)
                            || budget.refusesBoardReview(candidate);
                } catch (RuntimeException unreadable) {
                    log.warn(
                            "Scan {} waits: the board review switch could not be read ({})",
                            candidate.review().id(),
                            unreadable.getClass().getSimpleName());
                    continue;
                }
                if (boardRefused) {
                    transactions.executeWithoutResult(status -> closeForBoardSwitch(scans.lock(
                            candidate.review().workspaceId(), candidate.review().id())));
                    continue;
                }
                reuse.reuseListed(
                        candidate.review().workspaceId(),
                        candidate.review().id(),
                        candidate.createdAt().plus(limits.scanDeadline()));
                transactions.executeWithoutResult(status -> advance(scans.lock(
                        candidate.review().workspaceId(), candidate.review().id())));
            } catch (ScanService.EnumerationFailure failure) {
                enumerated &= closeAfterFailure(candidate, failure, failure.reason());
            } catch (ReviewMemberAiPolicy.BoardSwitchUnreadable unreadable) {
                // The binding reads the rule again; that read failing is no answer either.
                log.warn(
                        "Scan {} waits: the board review switch could not be read ({})",
                        candidate.review().id(),
                        Objects.requireNonNullElse(unreadable.getCause(), unreadable)
                                .getClass()
                                .getSimpleName());
            } catch (RuntimeException failure) {
                log.warn("Scan {} advance failed", candidate.review().id(), failure);
                enumerated &= closeAfterFailure(candidate, failure, ReviewStopReason.ERROR);
            }
        }
    }

    /** Ends a scan whose item is gone at once: the board review switch, the budget, reuse and the listing need the item. */
    private ScanExecutionSnapshot load(ReviewScanStore.ActiveScan active) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var state = scans.lock(active.workspaceId(), active.reviewId());
            if (state.itemRemoved()) advance(state);
            return state;
        }));
    }

    public void advance(ScanExecutionSnapshot state) {
        if (state.status() != ReviewStatus.QUEUED && state.status() != ReviewStatus.RUNNING) return;
        var review = state.review();
        var active = jobs.findActiveId(review.id(), review.workspaceId(), ACTIVE);
        if (active.isPresent()) {
            if (state.itemRemoved() && !state.cancellationRequested())
                lifecycle.cancel(review.workspaceId(), active.get(), ReviewJobCancellationReason.REVIEW_ENDED);
            else if (mustEnd(state)) lifecycle.cancel(review.workspaceId(), active.get());
            return;
        }
        if (jobs.hasUnsettledInvocation(review.workspaceId(), review.id())) return;
        if (state.cancellationRequested()) {
            close(state, ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
            return;
        }
        if (state.itemRemoved()) {
            close(state, ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
            // The stop reason is that of a person's cancellation, so only this record names the cause.
            TransactionCallbacks.afterCommit(() -> log.atInfo()
                    .addKeyValue("event.name", "practice_review.item_removed")
                    .addKeyValue("review.id", review.id())
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, review.workspaceId())
                    .log("Scan ended because its item was removed"));
            return;
        }
        if (hasUnknownAttributionCancellation(review)) {
            closeForUnknownAttribution(state);
            return;
        }
        // Capacity ends a job only when no room can come, so the scan's next file would end the same way.
        if (jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                review.id(), review.workspaceId(), ReviewJobCancellationReason.NO_SANDBOX_ROOM)) {
            close(state, ReviewStatus.CANCELLED, ReviewStopReason.NO_SANDBOX_ROOM);
            return;
        }
        // A file whose claim the board review switch refused ends the scan with that reason; its files would be refused
        // alike.
        if (jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                review.id(), review.workspaceId(), ReviewJobCancellationReason.BOARD_REVIEWS_OFF)) {
            closeForBoardSwitch(state);
            return;
        }
        // A file refused because it could no longer go on ends the scan, as a refused review ends: what it measured
        // stays. A withheld file does not count as measured: the refused file itself is withheld as not run. Each file
        // is queued under the access of its queueing, so a narrowing between files stops no file.
        var refused = jobs.findAuthorityRefusal(review.id(), review.workspaceId());
        if (refused.isPresent()) {
            close(
                    state,
                    state.judged() + state.reused() > 0 ? ReviewStatus.PARTIAL : ReviewStatus.CANCELLED,
                    ReviewStopReason.valueOf(refused.orElseThrow()));
            return;
        }
        if (pastDeadline(state)) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.DEADLINE);
            return;
        }
        if (!state.inventoryRecorded()) return;
        if (!state.inventoryComplete()
                || state.listedPracticeIds().size() != review.practices().size())
            throw new ScanService.EnumerationFailure(ReviewStopReason.ENUMERATION_FAILED);
        var pending = scans.pending(review.workspaceId(), review.id(), ScanService.PAGE_SIZE);
        if (pending.isEmpty()) {
            var settled = scans.lock(review.workspaceId(), review.id());
            boolean complete = settled.judged() + settled.reused() == settled.listed() && settled.withheld() == 0;
            close(
                    settled,
                    complete ? ReviewStatus.COMPLETE : ReviewStatus.PARTIAL,
                    complete
                            ? null
                            : settled.withheld() > 0
                                    ? ReviewStopReason.RESULT_WITHHELD
                                    : ReviewStopReason.EXECUTION_INCOMPLETE);
            return;
        }
        long item = pending.getFirst().item().itemId();
        var selected = pending.stream()
                .filter(assignment -> assignment.item().itemId() == item)
                .toList();
        boolean permits;
        try {
            permits = budget.permits(state, selected);
        } catch (ScanBudget.PermissionLost denied) {
            if (denied.reason == ReviewStopReason.BOARD_REVIEWS_OFF) closeForBoardSwitch(state);
            else
                close(
                        state,
                        state.judged() + state.reused() > 0 ? ReviewStatus.PARTIAL : ReviewStatus.CANCELLED,
                        denied.reason);
            return;
        } catch (ScanBudgetNotChosenException unchosen) {
            // The scan waits as a held review job does: a later tick asks again, until the scan's deadline.
            log.debug("Scan {} waits: nobody has chosen the monthly budget that pays for it", review.id());
            starts.requeue(review.workspaceId(), review.id());
            return;
        } catch (ScanUsageUnverifiableException unverifiable) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.USAGE_UNVERIFIABLE);
            return;
        } catch (ReviewJobStateConflictException changed) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.MODEL_CHANGED);
            return;
        } catch (ScanAttributionUnknownException unattributed) {
            closeForUnknownAttribution(state);
            return;
        } catch (ScanModelUnavailableException unavailable) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.MODEL_UNAVAILABLE);
            return;
        }
        if (!permits) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.BUDGET);
            return;
        }
        try {
            queue.enqueue(
                    review,
                    item,
                    selected.stream().map(assignment -> assignment.id()).toList());
            // Between two files nothing of the scan runs: it waits, as its next job does, until a claim starts it.
            starts.requeue(review.workspaceId(), review.id());
        } catch (ReviewJobStateConflictException changed) {
            close(state, ReviewStatus.PARTIAL, ReviewStopReason.MODEL_CHANGED);
        }
    }

    private boolean toolPaused(ScanExecutionSnapshot state) {
        return starts.sourceWait(
                        state.review().workspaceId(), state.review().item().itemId())
                == ReviewStart.SourceWait.PAUSED;
    }

    /** Whether the scan starts no further work, whatever is left of it. */
    private boolean mustEnd(ScanExecutionSnapshot state) {
        return state.cancellationRequested() || state.itemRemoved() || pastDeadline(state);
    }

    private boolean pastDeadline(ScanExecutionSnapshot state) {
        return !clock.instant().isBefore(state.createdAt().plus(limits.scanDeadline()));
    }

    /**
     * Closes a scan that the board review switch refuses, once no file runs: what it measured stays, and the files it did not
     * reach stay listed.
     */
    private void closeForBoardSwitch(ScanExecutionSnapshot state) {
        if (state.status() != ReviewStatus.QUEUED && state.status() != ReviewStatus.RUNNING) return;
        var review = state.review();
        var active = jobs.findActiveId(review.id(), review.workspaceId(), ACTIVE);
        if (active.isPresent()) {
            // With the switch as the reason, so settlement withholds the file's practices with it and the scan stays
            // closed.
            lifecycle.cancel(review.workspaceId(), active.get(), ReviewJobCancellationReason.BOARD_REVIEWS_OFF);
            return;
        }
        if (jobs.hasUnsettledInvocation(review.workspaceId(), review.id())) return;
        close(
                state,
                state.judged() + state.reused() > 0 ? ReviewStatus.PARTIAL : ReviewStatus.CANCELLED,
                ReviewStopReason.BOARD_REVIEWS_OFF);
    }

    private boolean hasUnknownAttributionCancellation(ReviewSnapshot review) {
        return jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                review.id(), review.workspaceId(), ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    private void closeForUnknownAttribution(ScanExecutionSnapshot state) {
        close(
                state,
                state.judged() + state.reused() > 0 ? ReviewStatus.PARTIAL : ReviewStatus.CANCELLED,
                ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    /**
     * Never fails the tick: the scans of other workspaces wait behind this one. A later tick tries again.
     * A scan whose work could not be read because the provider paused the tool stays open and waits for the end of the
     * pause.
     *
     * @return false when the scan had the one listing of the tick and could not close. Another scan then takes the
     *     listing, or this one would take it on every tick and no other scan would ever be listed.
     */
    private boolean closeAfterFailure(
            ScanExecutionSnapshot candidate, RuntimeException cause, ReviewStopReason reason) {
        try {
            boolean paused = cause instanceof ItemCaptureException unread
                    && unread.code() == ItemCaptureCode.SOURCE_NOT_READY
                    && toolPaused(candidate);
            transactions.executeWithoutResult(status -> {
                var state = scans.lock(
                        candidate.review().workspaceId(), candidate.review().id());
                if (state.status() != ReviewStatus.QUEUED && state.status() != ReviewStatus.RUNNING) return;
                // The removal explains the failure: the work went while the driver read it.
                if (state.itemRemoved()) {
                    advance(state);
                    return;
                }
                if (paused) {
                    starts.requeue(state.review().workspaceId(), state.review().id());
                    return;
                }
                if (jobs.findActiveId(state.review().id(), state.review().workspaceId(), ACTIVE)
                        .isEmpty())
                    close(state, state.inventoryRecorded() ? ReviewStatus.PARTIAL : ReviewStatus.FAILED, reason);
            });
            return true;
        } catch (RuntimeException failure) {
            log.warn(
                    "Scan {} could not close after a failure",
                    candidate.review().id(),
                    failure);
            return candidate.inventoryRecorded();
        }
    }

    private void close(ScanExecutionSnapshot state, ReviewStatus status, @Nullable ReviewStopReason reason) {
        var now = clock.instant();
        reviews.complete(
                state.review().workspaceId(),
                state.review().id(),
                new ReviewCompletion(status, reason, now, state.createdAt()));
    }
}
