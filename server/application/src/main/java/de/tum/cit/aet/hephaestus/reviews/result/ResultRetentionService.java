package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeTrialProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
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
 * creation, then every result that no remaining feedback cites and
 * no running review reads, counted from when it was recorded. A result therefore stays as long as the latest delivery
 * that cites it. The versions of an edited feedback go together, counted from the newest (ADR 0184). It also clears the
 * report of each trial once {@link PracticeTrialProperties#retention()} has passed since the trial ended.
 */
@Slf4j
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultRetentionService {
    static final int RESULT_BATCH = 500;

    private final ReviewRepository reviews;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ItemIndexService items;
    private final FeedbackErasure erasure;
    private final PrivateFeedbackCalls privateCalls;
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
        var workspaces = new TreeSet<>(erasure.workspacesWithExpired(cutoff));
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
        erasure.deleteExpired(workspaceId, cutoff);
        // Then results, in batches: the first run after an upgrade can find years of them.
        Integer erased;
        do {
            erased = transaction.execute(status -> {
                var ids = results.expiredUnreferencedIds(workspaceId, cutoff, RESULT_BATCH);
                if (ids.isEmpty()) return 0;
                // Lock the reviews that recorded the results in ID order before the results.
                var touched = new TreeSet<UUID>(Comparator.comparing(UUID::toString));
                var worked = new TreeSet<Long>();
                for (var result : results.findByWorkspaceIdAndIdIn(workspaceId, ids)) {
                    touched.add(result.getReviewId());
                    worked.add(result.getItemId());
                }
                for (var review : touched)
                    if (reviews.lockByIdAndWorkspaceId(review, workspaceId).isEmpty())
                        throw new IllegalStateException("The retained review is missing.");
                // Then the items, as admission does: a result gives a problem a sighting only under its item's lock,
                // so a problem that loses its last sighting below gets no new one before commit.
                for (long item : worked) items.lock(workspaceId, item);
                // FOR UPDATE, in the id order of every deletion of results: unlike the lock of a mark (FOR NO KEY
                // UPDATE), it keeps a new feedback citation out until commit, so the set chosen below is the set
                // deleted.
                if (!results.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new))
                        .containsAll(ids)) throw new IllegalStateException("The retained result is missing.");
                var deleted = results.withoutFeedbackBasis(workspaceId, ids.toArray(UUID[]::new));
                var sighted = problems.findSightedIds(workspaceId, deleted.toArray(UUID[]::new));
                privateCalls.clearEarlierResults(workspaceId, deleted);
                results.keepReplaced(workspaceId, deleted.toArray(UUID[]::new));
                int removed = results.deleteWithoutFeedbackBasis(workspaceId, deleted.toArray(UUID[]::new));
                problems.deleteWithoutSighting(workspaceId, sighted.toArray(UUID[]::new));
                return removed;
            });
        } while (erased != null && erased == RESULT_BATCH);
    }
}
