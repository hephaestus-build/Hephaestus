package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseRetention;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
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
public class ReviewBatchDriver {
    private final ReviewBatchRepository batches;
    private final ReviewBatchScopeQuery scope;
    private final ReviewBatchSubmitter submitter;
    private final WorkspaceQueries workspaces;
    private final ReviewBudget budget;
    private final RunModelRoutes models;
    private final ReviewBatchProperties properties;
    private final Clock clock;
    private final CaseRetention cases;
    private final Workspaces directory;

    private static final int PAGE_SIZE = 5;
    // PostgreSQL compares UUID bytes as unsigned values.
    private static final Comparator<ReviewBatch> OLDEST = Comparator.comparing(ReviewBatch::getUpdatedAt)
            .thenComparing(batch -> batch.getId().toString());

    @OrganizationJob
    @Scheduled(fixedDelay = 120000, initialDelay = 120000)
    @SchedulerLock(name = "review-batch-driver", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void tick() {
        for (var batch : nextBatches()) {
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

    /** Keep separate limits for running and paused batches, even when they belong to different workspaces. */
    List<ReviewBatch> nextBatches() {
        var running = new ArrayList<ReviewBatch>();
        var paused = new ArrayList<ReviewBatch>();
        var page = PageRequest.ofSize(PAGE_SIZE);
        for (long workspace : directory.idsOfOrganization()) {
            try {
                OrganizationJobs.workspace(workspace).run(() -> {
                    running.addAll(batches.findByWorkspaceIdAndStatusOrderByUpdatedAtAscIdAsc(
                            workspace, ReviewBatchStatus.RUNNING, page));
                    paused.addAll(batches.findByWorkspaceIdAndStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(
                            workspace, ReviewBatchStatus.PAUSED, ReviewBatchPauseReason.PAUSED_BY_ADMIN, page));
                });
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not read review batches in workspace {} ({})",
                        workspace,
                        failure.getClass().getSimpleName());
            }
        }
        return Stream.concat(
                        running.stream().sorted(OLDEST).limit(PAGE_SIZE),
                        paused.stream().sorted(OLDEST).limit(PAGE_SIZE))
                .toList();
    }

    void advance(ReviewBatch batch) {
        OrganizationJobs.workspace(batch.getWorkspaceId()).run(() -> advanceItems(batch));
    }

    private void advanceItems(ReviewBatch batch) {
        boolean automaticallyPaused = batch.getStatus() == ReviewBatchStatus.PAUSED
                && batch.getPauseReason() != ReviewBatchPauseReason.PAUSED_BY_ADMIN;
        if (batch.getStatus() != ReviewBatchStatus.RUNNING && !automaticallyPaused) return;
        var workspace = workspaces.findById(batch.getWorkspaceId()).orElse(null);
        var ids = scope.next(batch.getWorkspaceId(), batch.getId(), batch.getCursorItemId(), properties.batchSize());
        if (ids.isEmpty()) {
            batch.complete(clock.instant());
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        ReviewBatchPauseReason reason = workspace == null || !workspace.active()
                ? ReviewBatchPauseReason.WORKSPACE_UNAVAILABLE
                : !models.hasReadyModel(batch.getWorkspaceId(), RunModelUse.PRACTICE_REVIEW)
                        ? ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND
                        : !budget.canRequest(batch.getWorkspaceId()) ? ReviewBatchPauseReason.BUDGET_EXHAUSTED : null;
        if (reason != null) {
            batch.pause(reason);
            batch.setUpdatedAt(clock.instant());
            batches.save(batch);
            return;
        }
        batch.resume();
        for (long itemId : ids) {
            try {
                switch (submitter.offer(batch, itemId)) {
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
                log.warn("Could not request review for item {} in batch {}", itemId, batch.getId(), failure);
                batch.setFailedCount(batch.getFailedCount() + 1);
            }
            batch.setCursorItemId(itemId);
        }
        batch.setUpdatedAt(clock.instant());
        batches.save(batch);
    }
}
