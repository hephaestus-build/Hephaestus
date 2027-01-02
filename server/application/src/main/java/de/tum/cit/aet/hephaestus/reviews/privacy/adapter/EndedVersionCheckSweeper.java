package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Deletes the checks of submitted versions that have ended (ADR 0165), with the feedback that rests on them, and clears
 * the trial report that can quote them: nothing derived from a version outlives
 * it. The review stays.
 *
 * <p>One transaction for each review. It locks the review, then the item, then the checks, the order that admission takes, so no admission reads a check between the read and the delete. Before
 * these locks it takes the workspace's context fence, but only for a review whose checks it will erase: a review with
 * no checks, or with an unfinished run, does not hold back the workspace's turns. It locks no version,
 * because an end is permanent. A review with an unfinished run waits for a later run.
 *
 * <p>A run that stops at its deadline records where, and the next run goes on from there, so reviews that stay for ever
 * never hide the ones after them.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Deletes the checks of ended versions in every workspace")
class EndedVersionCheckSweeper {

    private static final Logger log = LoggerFactory.getLogger(EndedVersionCheckSweeper.class);

    static final int PAGE = 200;

    /** A run starts no review after this, so it normally ends inside {@code lockAtMostFor}. */
    static final Duration BUDGET = Duration.ofMinutes(4);

    /** The cursor before the first review. */
    private static final UUID HEAD = new UUID(0, 0);

    private final EndedVersionRepository reviews;
    private final CheckRepository checks;
    private final DerivedCheckEraser eraser;
    private final CriterionChecks answers;
    private final ConversationContextLocks context;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final ReviewRuntimeQuery runtime;
    private final CleanupRuns.Cleanup cleanup;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** The last review that a run which stopped at its deadline handled; the head after a complete pass. */
    private final PerOrganization<UUID> resumeAfter = new PerOrganization<>(() -> HEAD);

    EndedVersionCheckSweeper(
            EndedVersionRepository reviews,
            CheckRepository checks,
            DerivedCheckEraser eraser,
            CriterionChecks answers,
            ConversationContextLocks context,
            ItemIndexService items,
            SubmittedVersions versions,
            ReviewRuntimeQuery runtime,
            CleanupRuns runs,
            PlatformTransactionManager transactions,
            Clock clock) {
        this.reviews = reviews;
        this.checks = checks;
        this.eraser = eraser;
        this.answers = answers;
        this.context = context;
        this.items = items;
        this.versions = versions;
        this.runtime = runtime;
        this.cleanup = runs.cleanup("board_result_cleanup");
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(60);
        this.clock = clock;
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 45 * * * *")
    @SchedulerLock(name = "ended-version-checks", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One run without the scheduler lock, for a test that drives it. */
    public void sweepNow() {
        var run = new Run();
        try {
            pass(run, clock.instant().plus(BUDGET));
        } catch (RuntimeException e) {
            cleanup.failed(run.removed);
            throw e;
        }
        if (run.failed) cleanup.failed(run.removed);
        else cleanup.ended(run.removed, !run.incomplete);
        if (run.removed > 0) log.info("board.checks: removed content of {} row(s) of ended versions", run.removed);
    }

    /** Reads every review once, from where the last run stopped, until the deadline. */
    private void pass(Run run, Instant deadline) {
        UUID cursor = resumeAfter.current();
        boolean fromHead = HEAD.equals(cursor);
        while (true) {
            var page = reviews.page(cursor, PAGE);
            var handled = sweepPage(page, run, deadline);
            if (!page.isEmpty() && !page.getLast().getReviewId().equals(handled)) {
                cursor = Objects.requireNonNull(handled);
                run.incomplete = true;
                break;
            }
            boolean end = page.size() < PAGE;
            if (end && fromHead) {
                cursor = HEAD;
                break;
            }
            // A pass that began further on goes round to the reviews before its start.
            fromHead |= end;
            cursor = end ? HEAD : Objects.requireNonNull(handled);
            if (!clock.instant().isBefore(deadline)) {
                run.incomplete = true;
                break;
            }
        }
        resumeAfter.set(cursor);
    }

    /** Handles the page in its order until the deadline, at least one review, and returns the last one handled. */
    private @Nullable UUID sweepPage(List<ReviewedVersion> page, Run run, Instant deadline) {
        var verdicts = new HashMap<UUID, Verdict>();
        page.stream()
                .collect(
                        Collectors.groupingBy(ReviewedVersion::getWorkspaceId, LinkedHashMap::new, Collectors.toList()))
                .forEach((workspaceId, reviewed) ->
                        OrganizationJobs.workspace(workspaceId).run(() -> judge(workspaceId, reviewed, verdicts)));
        UUID handled = null;
        for (var review : page) {
            if (handled != null && !clock.instant().isBefore(deadline)) break;
            switch (verdicts.getOrDefault(review.getReviewId(), Verdict.KEEP)) {
                case ENDED ->
                    OrganizationJobs.workspace(review.getWorkspaceId()).run(() -> delete(review, run));
                case UNKNOWN -> unknown(review, run);
                case KEEP -> {}
            }
            handled = review.getReviewId();
        }
        return handled;
    }

    private enum Verdict {
        ENDED,
        UNKNOWN,
        KEEP
    }

    private void judge(long workspaceId, List<ReviewedVersion> submitted, Map<UUID, Verdict> verdicts) {
        // A review with nothing left to remove needs no verdict, so it is never locked or reported.
        var ids = submitted.stream().map(ReviewedVersion::getReviewId).toList();
        var holding = new HashSet<>(reviews.holdingContent(workspaceId, ids.toArray(UUID[]::new)));
        transaction.executeWithoutResult(status -> holding.addAll(answers.holding(workspaceId, ids)));
        var reviewed = submitted.stream()
                .filter(review -> holding.contains(review.getReviewId()))
                .toList();
        if (reviewed.isEmpty()) return;
        var itemRows = items.submissionIds(
                workspaceId,
                reviewed.stream().map(ReviewedVersion::getItemId).distinct().toList());
        Map<ReviewedVersion, SubmittedVersions.Ref> refs = new LinkedHashMap<>();
        for (var review : reviewed) {
            var item = itemRows.get(review.getItemId());
            var ref = item == null ? null : SubmittedVersions.Ref.of(item, review.getItemVersion());
            if (ref == null) verdicts.put(review.getReviewId(), Verdict.UNKNOWN);
            else refs.put(review, ref);
        }
        if (refs.isEmpty()) return;
        var states = versions.states(workspaceId, List.copyOf(refs.values()));
        refs.forEach((review, ref) -> verdicts.put(
                review.getReviewId(),
                states.get(ref) == SubmittedVersions.State.AVAILABLE ? Verdict.KEEP : Verdict.ENDED));
    }

    /** Deleting on a guess cannot be undone, so the checks stay and the run says that work remains. */
    private static void unknown(ReviewedVersion review, Run run) {
        run.incomplete = true;
        log.warn(
                "board.checks: a board review names no version; its checks stay:" + " workspaceId={}, reviewId={}",
                review.getWorkspaceId(),
                review.getReviewId());
    }

    private void delete(ReviewedVersion review, Run run) {
        long workspaceId = review.getWorkspaceId();
        try {
            Integer removed = transaction.execute(status -> {
                boolean erases = erasesChecks(workspaceId, review.getReviewId());
                if (erases) context.exclude(List.of(workspaceId));
                if (reviews.lockReview(workspaceId, review.getReviewId()).isEmpty()) return 0;
                if (unfinished(workspaceId, review.getReviewId())) return null;
                items.lock(workspaceId, review.getItemId());
                var ids = reviews.checkIds(workspaceId, review.getReviewId());
                int erased = 0;
                if (!ids.isEmpty()) {
                    // The read before the locks saw nothing to erase: a later run takes the fence first.
                    if (!erases) return null;
                    checks.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new));
                    // Nothing derived from an ended version stays, so an answer that showed feedback from it goes too.
                    erased = eraser.erase(workspaceId, ids, CheckErasureCause.WITHDRAWAL);
                }
                if (answered(workspaceId, review.getReviewId())) {
                    if (!erases) return null;
                    eraser.eraseVersion(
                            workspaceId,
                            review.getItemId(),
                            review.getReviewId(),
                            Objects.requireNonNull(review.getItemVersion()));
                    erased++;
                }
                return erased + reviews.clearTrialReports(workspaceId, new UUID[] {review.getReviewId()});
            });
            if (removed == null) run.incomplete = true;
            else run.removed += removed;
        } catch (ResponseStatusException e) {
            // A copy of feedback still waits for its cleanup receipt: the next run asks again.
            if (!HttpStatus.CONFLICT.equals(e.getStatusCode())) failed(review, e, run);
            else run.incomplete = true;
        } catch (RuntimeException e) {
            failed(review, e, run);
        }
    }

    /** Read with no lock: whether the review holds checks and has no unfinished run. */
    private boolean erasesChecks(long workspaceId, UUID review) {
        return (!reviews.checkIds(workspaceId, review).isEmpty() || answered(workspaceId, review))
                && !unfinished(workspaceId, review);
    }

    private boolean answered(long workspaceId, UUID review) {
        return !answers.holding(workspaceId, List.of(review)).isEmpty();
    }

    /** Whether a run of the review is queued or running. */
    private boolean unfinished(long workspaceId, UUID review) {
        return !runtime.activeJobIds(workspaceId, review).isEmpty();
    }

    /** One review's failure leaves the others' deletion due, so the run goes on. */
    private static void failed(ReviewedVersion review, RuntimeException e, Run run) {
        run.failed = true;
        log.warn(
                "board.checks: deletion failed: workspaceId={}, reviewId={}, error={}",
                review.getWorkspaceId(),
                review.getReviewId(),
                e.getClass().getSimpleName());
    }

    private static final class Run {
        private int removed;
        private boolean incomplete;
        private boolean failed;
    }
}
