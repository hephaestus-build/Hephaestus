package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics.Job;
import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics.Outcome;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRuntimeQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deletes the results of submitted versions that have ended (ADR 0165), with the feedback and advice that rest on them:
 * nothing derived from a version outlives it. The review stays.
 *
 * <p>One transaction for each review. It locks the review and the reviews that reuse its results, then the item, then
 * the results, the order that admission takes, so no admission reads a result between the read and the delete. It locks
 * no version, because an end is permanent. A review with an unfinished job waits for a later run.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Deletes the results of ended versions in every workspace")
class EndedVersionResultSweeper {

    private static final Logger log = LoggerFactory.getLogger(EndedVersionResultSweeper.class);

    static final int PAGE = 200;

    /** A run starts no page after this, so it normally ends inside {@code lockAtMostFor}. */
    static final Duration BUDGET = Duration.ofMinutes(4);

    private final EndedVersionRepository reviews;
    private final ResultRepository results;
    private final DerivedResultEraser eraser;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final ReviewRuntimeQuery runtime;
    private final PrivacyJobMetrics metrics;
    private final TransactionTemplate transaction;
    private final Clock clock;

    EndedVersionResultSweeper(
            EndedVersionRepository reviews,
            ResultRepository results,
            DerivedResultEraser eraser,
            ItemIndexService items,
            SubmittedVersions versions,
            ReviewRuntimeQuery runtime,
            PrivacyJobMetrics metrics,
            PlatformTransactionManager transactions,
            Clock clock) {
        this.reviews = reviews;
        this.results = results;
        this.eraser = eraser;
        this.items = items;
        this.versions = versions;
        this.runtime = runtime;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(60);
        this.clock = clock;
    }

    @Scheduled(cron = "0 45 * * * *")
    @SchedulerLock(name = "ended-version-results", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One run without the scheduler lock, for a test that drives it. */
    public void sweepNow() {
        var run = new Run();
        Instant deadline = clock.instant().plus(BUDGET);
        try {
            UUID after = new UUID(0, 0);
            List<ReviewedVersion> page;
            do {
                page = reviews.page(after, PAGE);
                sweepPage(page, run);
                if (!page.isEmpty()) after = page.getLast().getReviewId();
            } while (page.size() == PAGE && clock.instant().isBefore(deadline));
            if (page.size() == PAGE) run.incomplete = true;
        } catch (RuntimeException e) {
            metrics.recordAffected(Job.TEAM_RESULT_CLEANUP, run.deleted);
            metrics.record(Job.TEAM_RESULT_CLEANUP, Outcome.FAILURE);
            throw e;
        }
        metrics.recordAffected(Job.TEAM_RESULT_CLEANUP, run.deleted);
        metrics.record(Job.TEAM_RESULT_CLEANUP, run.outcome());
        if (run.deleted > 0) log.info("team.results: deleted {} row(s) of ended versions", run.deleted);
    }

    private void sweepPage(List<ReviewedVersion> page, Run run) {
        page.stream()
                .collect(
                        Collectors.groupingBy(ReviewedVersion::getWorkspaceId, LinkedHashMap::new, Collectors.toList()))
                .forEach((workspaceId, reviewed) -> sweepWorkspace(workspaceId, reviewed, run));
    }

    private void sweepWorkspace(long workspaceId, List<ReviewedVersion> reviewed, Run run) {
        var itemRows = items.findAll(
                workspaceId,
                reviewed.stream().map(ReviewedVersion::getItemId).distinct().toList());
        Map<ReviewedVersion, SubmittedVersions.Ref> refs = new LinkedHashMap<>();
        for (var review : reviewed) {
            var item = itemRows.get(review.getItemId());
            if (item == null || !item.kind().value().startsWith("team.")) {
                // A team review of other work reads no submitted version; one that says it does is a writer defect.
                if ("SUBMITTED_VERSION".equals(review.getVersionKind())) unknown(review, run);
                continue;
            }
            var ref = ref(review, item.sourceId());
            if (ref == null) unknown(review, run);
            else refs.put(review, ref);
        }
        if (refs.isEmpty()) return;
        var states = versions.states(workspaceId, List.copyOf(refs.values()));
        refs.forEach((review, ref) -> {
            switch (states.getOrDefault(ref, SubmittedVersions.State.UNKNOWN)) {
                case ENDED -> delete(review, run);
                case UNKNOWN -> unknown(review, run);
                case AVAILABLE -> {}
            }
        });
    }

    /** The version that the review reads, or null where the row names none that a writer may record. */
    private static SubmittedVersions.@Nullable Ref ref(ReviewedVersion review, @Nullable Long teamItem) {
        var version = review.getItemVersion();
        if (!"SUBMITTED_VERSION".equals(review.getVersionKind()) || teamItem == null || version == null) return null;
        try {
            return new SubmittedVersions.Ref(teamItem, UUID.fromString(version));
        } catch (IllegalArgumentException notAVersionId) {
            return null;
        }
    }

    /** Deleting on a guess cannot be undone, so the results stay and the run says that work remains. */
    private static void unknown(ReviewedVersion review, Run run) {
        run.incomplete = true;
        log.warn(
                "team.results: a review of team work names no known submitted version; its results stay:"
                        + " workspaceId={}, reviewId={}",
                review.getWorkspaceId(),
                review.getReviewId());
    }

    private void delete(ReviewedVersion review, Run run) {
        long workspaceId = review.getWorkspaceId();
        try {
            Integer deleted = transaction.execute(status -> {
                var locked = reviews.lockReviewAndReusers(workspaceId, review.getReviewId());
                if (locked.isEmpty()) return 0;
                if (locked.stream().anyMatch(id -> unfinished(workspaceId, id))) return null;
                items.lock(workspaceId, review.getItemId());
                var ids = reviews.resultIds(workspaceId, review.getReviewId());
                if (ids.isEmpty()) return 0;
                results.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new));
                return eraser.erase(workspaceId, ids);
            });
            if (deleted == null) run.incomplete = true;
            else run.deleted += deleted;
        } catch (ResponseStatusException e) {
            // A copy of feedback still waits for its cleanup receipt: the next run asks again.
            if (!HttpStatus.CONFLICT.equals(e.getStatusCode())) failed(review, e, run);
            else run.incomplete = true;
        } catch (RuntimeException e) {
            failed(review, e, run);
        }
    }

    /** Whether a job of the review is queued or running, or still waits for settlement. */
    private boolean unfinished(long workspaceId, UUID review) {
        return !runtime.activeJobIds(workspaceId, review).isEmpty()
                || !runtime.unsettledJobIds(workspaceId, review).isEmpty();
    }

    /** One review's failure leaves the others' deletion due, so the run goes on. */
    private static void failed(ReviewedVersion review, RuntimeException e, Run run) {
        run.failed = true;
        log.warn(
                "team.results: deletion failed: workspaceId={}, reviewId={}, error={}",
                review.getWorkspaceId(),
                review.getReviewId(),
                e.getClass().getSimpleName());
    }

    private static final class Run {
        private int deleted;
        private boolean incomplete;
        private boolean failed;

        private Outcome outcome() {
            if (failed) return Outcome.FAILURE;
            return incomplete ? Outcome.INCOMPLETE : Outcome.SUCCESS;
        }
    }
}
