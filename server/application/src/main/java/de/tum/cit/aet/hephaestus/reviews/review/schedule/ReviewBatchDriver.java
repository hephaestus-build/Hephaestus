package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.CaseRetention;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
@WorkspaceAgnostic("Selects active batches across workspaces; each mutation retains its workspace")
public class ReviewBatchDriver {
    private final ReviewBatchRepository batches;
    private final ReviewBatchScopeQuery scope;
    private final ReviewBatchSubmitter submitter;
    private final WorkspaceQueries workspaces;
    private final ReviewBudget budget;
    private final RunModelRoutes models;
    private final ReviewBatchProperties properties;
    private final Clock clock;
    private final ReviewRepository reviews;
    private final ReviewBatchSpend spend;
    private final ScanScopes scanScopes;
    private final CaseRetention cases;

    @Scheduled(fixedDelay = 120000, initialDelay = 120000)
    @SchedulerLock(name = "review-batch-driver", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void tick() {
        var running = batches.findByStatusOrderByUpdatedAtAscIdAsc(ReviewBatchStatus.RUNNING, PageRequest.ofSize(5));
        var automaticallyPaused = batches.findByStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(
                ReviewBatchStatus.PAUSED, ReviewBatchPauseReason.PAUSED_BY_ADMIN, PageRequest.ofSize(5));
        for (var batch :
                Stream.concat(running.stream(), automaticallyPaused.stream()).toList()) {
            try {
                advance(batch);
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not advance review batch {} in workspace {}",
                        batch.getId(),
                        batch.getWorkspaceId(),
                        failure);
            }
        }
        // Saved cases need a pass even when no batch runs, because their access ends with time.
        try {
            cases.purge();
        } catch (RuntimeException failure) {
            log.warn("case.retention: the pass over the saved cases failed", failure);
        }
    }

    void advance(ReviewBatch batch) {
        boolean automaticallyPaused = batch.getStatus() == ReviewBatchStatus.PAUSED
                && batch.getPauseReason() != ReviewBatchPauseReason.PAUSED_BY_ADMIN;
        if (batch.getStatus() != ReviewBatchStatus.RUNNING && !automaticallyPaused) return;
        var workspace = workspaces.findById(batch.getWorkspaceId()).orElse(null);
        boolean scan = scanScopes.contains(batch.getKind());
        if (scan
                && workspace != null
                && workspace.active()
                && reviews.existsByWorkspaceIdAndKindAndStatusIn(
                        batch.getWorkspaceId(), ReviewKind.SCAN, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING))) {
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        var ids = scope.next(
                batch.getWorkspaceId(), batch.getId(), batch.getCursorItemId(), scan ? 1 : properties.batchSize());
        if (ids.isEmpty()) {
            batch.complete(clock.instant());
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        var remaining = spend.remaining(batch);
        if (batch.getOrigin() == ReviewBatchOrigin.SCHEDULE && remaining.verified() && remaining.exhausted()) {
            batch.exhaustBudget(clock.instant());
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        ReviewBatchPauseReason reason = workspace == null || !workspace.active()
                ? ReviewBatchPauseReason.WORKSPACE_UNAVAILABLE
                : !models.hasReadyModel(batch.getWorkspaceId(), RunModelUse.PRACTICE_REVIEW)
                        ? ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND
                        : remaining.exhausted()
                                        || !budget.canRequest(
                                                batch.getWorkspaceId(),
                                                scan ? ReviewKind.SCAN : ReviewKind.ITEM,
                                                remaining.remainingUsd())
                                ? ReviewBatchPauseReason.BUDGET_EXHAUSTED
                                : null;
        if (reason != null) {
            batch.pause(reason);
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        batch.resume();
        for (long itemId : ids) {
            try {
                switch (submitter.offer(batch, itemId, remaining.remainingUsd())) {
                    case ReviewBatchSubmitter.SubmissionOutcome.Submitted ignored ->
                        batch.setSubmittedCount(batch.getSubmittedCount() + 1);
                    case ReviewBatchSubmitter.SubmissionOutcome.Skipped skipped -> batch.recordSkip(skipped.reason());
                    case ReviewBatchSubmitter.SubmissionOutcome.Deferred ignored -> {
                        batch.setUpdatedAt(clock.instant());
                        batches.save(batch);
                        return;
                    }
                    case ReviewBatchSubmitter.SubmissionOutcome.Paused paused -> {
                        batch.pause(paused.reason());
                        batch.setUpdatedAt(clock.instant());
                        batches.save(batch);
                        return;
                    }
                }
            } catch (RuntimeException failure) {
                // The place that threw such a code can tell why this server may not read the work, which can be
                // private.
                if (failure instanceof ItemCaptureException unread
                        && unread.code().shownToStaff() == ItemCaptureCode.ITEM_NOT_VISIBLE)
                    log.warn(
                            "Could not request review for item {} in batch {}: {}",
                            itemId,
                            batch.getId(),
                            ItemCaptureCode.ITEM_NOT_VISIBLE);
                else log.warn("Could not request review for item {} in batch {}", itemId, batch.getId(), failure);
                batch.setFailedCount(batch.getFailedCount() + 1);
            }
            batch.setCursorItemId(itemId);
        }
        batch.setUpdatedAt(clock.instant());
        batches.save(batch);
    }
}
