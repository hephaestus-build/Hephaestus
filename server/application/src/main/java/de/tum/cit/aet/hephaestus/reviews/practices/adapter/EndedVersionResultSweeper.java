package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics.Job;
import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics.Outcome;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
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
 * Deletes the results of submitted versions that have ended (ADR 0165), with the feedback and advice that rest on them,
 * and clears the staged content, the job output and the trial report that can quote them: nothing derived from a
 * version outlives it. The review stays.
 *
 * <p>One transaction for each review. It locks the review and the reviews that reuse its results, then the item, then
 * the results, the order that admission takes, so no admission reads a result between the read and the delete. Before
 * these locks it takes the workspace's context fence, but only for a review whose results it will erase: a review with
 * no results, or with an unfinished job, does not hold back the workspace's turns. A capture
 * can still add a reuse until the results are locked, so the job then asks again who uses them. It locks no version,
 * because an end is permanent. A review with an unfinished job waits for a later run.
 *
 * <p>A run that stops at its deadline records where, and the next run goes on from there, so reviews that stay for ever
 * never hide the ones after them.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Deletes the results of ended versions in every workspace")
class EndedVersionResultSweeper {

    private static final Logger log = LoggerFactory.getLogger(EndedVersionResultSweeper.class);

    static final int PAGE = 200;

    /** A run starts no review after this, so it normally ends inside {@code lockAtMostFor}. */
    static final Duration BUDGET = Duration.ofMinutes(4);

    /** The cursor before the first review. */
    private static final UUID HEAD = new UUID(0, 0);

    private final EndedVersionRepository reviews;
    private final ResultRepository results;
    private final DerivedResultEraser eraser;
    private final ConversationContextLocks context;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final ReviewRuntimeQuery runtime;
    private final ReviewJobOutputs outputs;
    private final PrivacyJobMetrics metrics;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** The last review that a run which stopped at its deadline handled; the head after a complete pass. */
    private volatile UUID resumeAfter = HEAD;

    EndedVersionResultSweeper(
            EndedVersionRepository reviews,
            ResultRepository results,
            DerivedResultEraser eraser,
            ConversationContextLocks context,
            ItemIndexService items,
            SubmittedVersions versions,
            ReviewRuntimeQuery runtime,
            ReviewJobOutputs outputs,
            PrivacyJobMetrics metrics,
            PlatformTransactionManager transactions,
            Clock clock) {
        this.reviews = reviews;
        this.results = results;
        this.eraser = eraser;
        this.context = context;
        this.items = items;
        this.versions = versions;
        this.runtime = runtime;
        this.outputs = outputs;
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
        try {
            pass(run, clock.instant().plus(BUDGET));
        } catch (RuntimeException e) {
            metrics.recordAffected(Job.TEAM_RESULT_CLEANUP, run.removed);
            metrics.record(Job.TEAM_RESULT_CLEANUP, Outcome.FAILURE);
            throw e;
        }
        metrics.recordAffected(Job.TEAM_RESULT_CLEANUP, run.removed);
        metrics.record(Job.TEAM_RESULT_CLEANUP, run.outcome());
        if (run.removed > 0) log.info("team.results: removed content of {} row(s) of ended versions", run.removed);
    }

    /** Reads every review once, from where the last run stopped, until the deadline. */
    private void pass(Run run, Instant deadline) {
        UUID cursor = resumeAfter;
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
        resumeAfter = cursor;
    }

    /** Handles the page in its order until the deadline, at least one review, and returns the last one handled. */
    private @Nullable UUID sweepPage(List<ReviewedVersion> page, Run run, Instant deadline) {
        var verdicts = new HashMap<UUID, Verdict>();
        page.stream()
                .collect(
                        Collectors.groupingBy(ReviewedVersion::getWorkspaceId, LinkedHashMap::new, Collectors.toList()))
                .forEach((workspaceId, reviewed) -> judge(workspaceId, reviewed, verdicts));
        UUID handled = null;
        for (var review : page) {
            if (handled != null && !clock.instant().isBefore(deadline)) break;
            switch (verdicts.getOrDefault(review.getReviewId(), Verdict.KEEP)) {
                case ENDED -> delete(review, run);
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
        holding.addAll(outputs.reviewsHoldingOutput(workspaceId, ids));
        var reviewed = submitted.stream()
                .filter(review -> holding.contains(review.getReviewId()))
                .toList();
        if (reviewed.isEmpty()) return;
        var itemRows = items.findAll(
                workspaceId,
                reviewed.stream().map(ReviewedVersion::getItemId).distinct().toList());
        Map<ReviewedVersion, SubmittedVersions.Ref> refs = new LinkedHashMap<>();
        for (var review : reviewed) {
            var item = itemRows.get(review.getItemId());
            if (item == null || !item.kind().isTeamWork()) {
                // A team review of other work reads no submitted version; one that says it does is a writer defect.
                if ("SUBMITTED_VERSION".equals(review.getVersionKind()))
                    verdicts.put(review.getReviewId(), Verdict.UNKNOWN);
                continue;
            }
            var ref = "SUBMITTED_VERSION".equals(review.getVersionKind())
                    ? SubmittedVersions.Ref.of(item.sourceId(), review.getItemVersion())
                    : null;
            if (ref == null) verdicts.put(review.getReviewId(), Verdict.UNKNOWN);
            else refs.put(review, ref);
        }
        if (refs.isEmpty()) return;
        var states = versions.states(workspaceId, List.copyOf(refs.values()));
        refs.forEach((review, ref) -> verdicts.put(
                review.getReviewId(),
                switch (states.getOrDefault(ref, SubmittedVersions.State.UNKNOWN)) {
                    case ENDED -> Verdict.ENDED;
                    case UNKNOWN -> Verdict.UNKNOWN;
                    case AVAILABLE -> Verdict.KEEP;
                }));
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
            Integer removed = transaction.execute(status -> {
                boolean erases = erasesResults(workspaceId, review.getReviewId());
                if (erases) context.exclude(List.of(workspaceId));
                var locked = reviews.lockReviewAndReusers(workspaceId, review.getReviewId());
                if (locked.isEmpty()) return 0;
                if (locked.stream().anyMatch(id -> unfinished(workspaceId, id))) return null;
                items.lock(workspaceId, review.getItemId());
                var ids = reviews.resultIds(workspaceId, review.getReviewId());
                int erased = 0;
                if (!ids.isEmpty()) {
                    // The read before the locks saw nothing to erase: a later run takes the fence first.
                    if (!erases) return null;
                    results.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new));
                    // A reuse takes a key share on its result: none commits unseen once the results are locked.
                    if (!locked.containsAll(reviews.reviewsUsingResults(workspaceId, review.getReviewId())))
                        return null;
                    // Nothing derived from an ended version stays, so an answer that read advice from it goes too.
                    erased = eraser.erase(workspaceId, ids, AdviceStaleCause.WITHDRAWAL);
                }
                return erased
                        + reviews.clearStagedContent(
                                workspaceId, review.getReviewId(), ReviewWithholdings.VERSION_UNAVAILABLE)
                        + outputs.clearSettled(workspaceId, review.getReviewId())
                        + reviews.clearTrialReport(workspaceId, review.getReviewId());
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

    /** Read with no lock: whether the review holds results and neither it nor a reuser has an unfinished job. */
    private boolean erasesResults(long workspaceId, UUID review) {
        return !reviews.resultIds(workspaceId, review).isEmpty()
                && !unfinished(workspaceId, review)
                && reviews.reviewsUsingResults(workspaceId, review).stream()
                        .noneMatch(reuser -> unfinished(workspaceId, reuser));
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
        private int removed;
        private boolean incomplete;
        private boolean failed;

        private Outcome outcome() {
            if (failed) return Outcome.FAILURE;
            return incomplete ? Outcome.INCOMPLETE : Outcome.SUCCESS;
        }
    }
}
