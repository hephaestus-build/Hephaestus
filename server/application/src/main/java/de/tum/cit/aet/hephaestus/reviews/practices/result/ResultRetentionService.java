package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeTrialProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ScanReportRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdviceStaleCause;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Erases what Hephaestus says about a person once {@link FeedbackRetentionProperties#feedbackRetention()} has passed,
 * the window that conversations use too: feedback counted from its delivery or, when it was never delivered, its
 * creation, then the raw proof of the scans that ended before, then every result that no remaining feedback cites and
 * no running review reads, counted from when it was recorded. A result therefore stays as long as the latest delivery
 * that cites it. It also clears the report of each trial once
 * {@link PracticeTrialProperties#retention()} has passed since the trial ended.
 */
@Slf4j
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultRetentionService {
    static final int FEEDBACK_BATCH = 500;
    static final int RESULT_BATCH = 500;

    private final ReviewRepository reviews;
    private final ResultRepository results;
    private final FeedbackRepository feedback;
    private final FeedbackCopyCleanupCustody custody;
    private final ScanReportService reports;
    private final ScanReportRepository reportRows;
    private final AdviceRedaction advice;
    private final FeedbackRetentionProperties retention;
    private final PracticeTrialProperties trials;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    @Scheduled(cron = "0 0 3 * * *")
    @SchedulerLock(name = "result-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Enumerates workspaces before each workspace's scoped retention transactions")
    public void purge() {
        var cutoff = clock.instant().minus(retention.feedbackRetention());
        var trialCutoff = clock.instant().minus(trials.retention());
        var workspaces = new TreeSet<>(feedback.workspacesWithExpiredFeedback(cutoff));
        workspaces.addAll(reviews.workspacesWithExpiredProof(cutoff, trialCutoff));
        for (var workspace : workspaces) {
            try {
                purgeWorkspace(workspace, cutoff);
                // A trial's report cites someone's work for a shorter period (ADR 0118 decision 8).
                new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> reviews.clearExpiredTrialReports(workspace, trialCutoff));
            } catch (RuntimeException e) {
                // One workspace's failure leaves the others' erasure due; the next run retries it.
                log.warn("result.retention: purge failed for workspaceId={}: {}", workspace, e.toString());
            }
        }
    }

    public void purgeWorkspace(long workspaceId, Instant cutoff) {
        var transaction = new TransactionTemplate(transactions);
        // Feedback first: a result stays while any feedback that cites it is kept.
        List<UUID> expired;
        do {
            expired = transaction.execute(status -> {
                var ids = feedback.expiredIds(workspaceId, cutoff, FEEDBACK_BATCH);
                if (ids.isEmpty()) return ids;
                custody.requireAcknowledged(workspaceId, ids);
                feedback.deleteByWorkspaceIdAndIds(workspaceId, ids.toArray(UUID[]::new));
                return ids;
            });
        } while (expired != null && expired.size() == FEEDBACK_BATCH);
        transaction.executeWithoutResult(status -> {
            for (var scan : reviews.expiredScanIds(workspaceId, cutoff)) reports.expire(workspaceId, scan);
        });
        // Then results, in batches: the first run after an upgrade can find years of them.
        Integer erased;
        do {
            erased = transaction.execute(status -> {
                var ids = results.expiredUnreferencedIds(workspaceId, cutoff, RESULT_BATCH);
                if (ids.isEmpty()) return 0;
                // Every review that the batch writes, before its results and in id order, as a workspace purge takes
                // them: the reviews that recorded the results, and those that cite them, whose reports change below.
                var touched = new TreeSet<UUID>(Comparator.comparing(UUID::toString));
                for (var result : results.findByWorkspaceIdAndIdIn(workspaceId, ids)) touched.add(result.getReviewId());
                reportRows.affectedReviewCounts(workspaceId, ids.toArray(UUID[]::new)).stream()
                        .map(ScanReportRepository.ReviewCount::getReviewId)
                        .forEach(touched::add);
                for (var review : touched)
                    if (reviews.lockByIdAndWorkspaceId(review, workspaceId).isEmpty())
                        throw new IllegalStateException("The retained review is missing.");
                // FOR UPDATE, in the id order of every advice redaction: unlike the JPA write lock (FOR NO KEY UPDATE),
                // it keeps a new feedback citation out until commit, so the set chosen below is the set deleted.
                if (results.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new)).size() != ids.size())
                    throw new IllegalStateException("The retained result is missing.");
                reports.eraseResultReferences(workspaceId, ids);
                // Advice loses its text only for a result that is deleted here.
                var deleted = results.withoutFeedbackBasis(workspaceId, ids.toArray(UUID[]::new));
                advice.beforeResultsDeleted(workspaceId, deleted, AdviceStaleCause.RETENTION);
                return results.deleteWithoutFeedbackBasis(workspaceId, deleted.toArray(UUID[]::new));
            });
        } while (erased != null && erased == RESULT_BATCH);
    }
}
