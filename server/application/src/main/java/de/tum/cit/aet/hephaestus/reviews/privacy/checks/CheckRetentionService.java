package de.tum.cit.aet.hephaestus.reviews.privacy.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.SentFeedback;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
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

/** Keep Checks, Findings and responses until the last activity on the work has left history. */
@Slf4j
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class CheckRetentionService {
    static final int CHECK_BATCH = 500;
    private static final int ITEM_BATCH = 50;

    private final ReviewRepository reviews;
    private final CheckRepository checks;
    private final ProblemRepository problems;
    private final CriterionChecks answers;
    private final SentFeedback sent;
    private final ItemIndexService items;
    private final FeedbackErasure erasure;
    private final OwnerScope owners;
    private final Retention history;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 0 3 * * *")
    @SchedulerLock(name = "check-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Enumerates workspaces before each workspace's scoped retention transactions")
    public void purge() {
        var cutoff = history.historyCutoff(clock.instant());
        var workspaces = new TreeSet<>(erasure.workspacesWithExpiredRecords(cutoff));
        workspaces.addAll(reviews.workspacesWithExpiredReviews(cutoff));
        for (var workspace : workspaces) {
            try {
                purgeWorkspace(workspace, cutoff);
                new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> reviews.clearExpiredTrialReports(workspace, cutoff));
            } catch (RuntimeException e) {
                // One workspace's failure leaves the others' erasure due; the next run retries it.
                log.warn("check.retention: purge failed for workspaceId={}: {}", workspace, e.toString());
            }
        }
    }

    public void purgeWorkspace(long workspaceId, Instant cutoff) {
        var transaction = new TransactionTemplate(transactions);
        erasure.deleteExpiredRecords(workspaceId, cutoff);
        // Then checks, in batches: the first run after an upgrade can find years of them.
        Integer erased;
        do {
            erased = transaction.execute(status -> {
                owners.keepWorkspaceJob(workspaceId);
                var ids = checks.expiredIds(workspaceId, cutoff, active(workspaceId, cutoff), CHECK_BATCH);
                if (ids.isEmpty()) return 0;
                // Lock the reviews that recorded the checks in ID order before the checks.
                var touched = new TreeSet<UUID>(Comparator.comparing(UUID::toString));
                var worked = new TreeSet<Long>();
                for (var check : checks.findByWorkspaceIdAndIdIn(workspaceId, ids)) {
                    touched.add(check.getReviewId());
                    worked.add(check.getItemId());
                }
                for (var review : touched)
                    if (reviews.lockByIdAndWorkspaceId(review, workspaceId).isEmpty())
                        throw new IllegalStateException("The retained review is missing.");
                // Then the items, as admission does: a check gives a problem a finding only under its item's lock,
                // so a problem that loses its last finding below gets no new one before commit.
                for (long item : worked) items.lock(workspaceId, item);
                // A mark or response that arrived while we waited can keep the whole item.
                if (!checks.lockInIdOrder(workspaceId, ids.toArray(UUID[]::new)).containsAll(ids))
                    throw new IllegalStateException("The retained check is missing.");
                erasure.holdPlans(workspaceId, worked);
                var deleted =
                        checks.stillExpired(workspaceId, ids.toArray(UUID[]::new), cutoff, active(workspaceId, cutoff));
                if (deleted.isEmpty()) return 0;
                var sighted = problems.findSightedIds(workspaceId, deleted.toArray(UUID[]::new));
                erasure.forgetWords(workspaceId, new FeedbackErasure.Sighted(worked, sighted));
                checks.keepReplaced(workspaceId, deleted.toArray(UUID[]::new));
                int removed = checks.deleteExpired(workspaceId, deleted.toArray(UUID[]::new));
                problems.deleteWithoutFinding(workspaceId, sighted.toArray(UUID[]::new));
                return removed;
            });
        } while (erased != null && erased == CHECK_BATCH);
        do {
            erased = transaction.execute(status -> purgeAnswers(workspaceId, cutoff));
        } while (erased != null && erased == ITEM_BATCH);
    }

    private Long[] active(long workspaceId, Instant cutoff) {
        return sent.activeItems(workspaceId, cutoff).toArray(Long[]::new);
    }

    /** The Checks and Findings of the next items, in the order of locks above. Returns how many items it looked at. */
    private int purgeAnswers(long workspaceId, Instant cutoff) {
        owners.keepWorkspaceJob(workspaceId);
        var worked = answers.expired(workspaceId, cutoff, sent.activeItems(workspaceId, cutoff), ITEM_BATCH);
        if (worked.isEmpty()) return 0;
        for (var review : answers.reviewsOf(workspaceId, worked)) reviews.lockByIdAndWorkspaceId(review, workspaceId);
        for (long item : worked) items.lock(workspaceId, item);
        erasure.holdPlans(workspaceId, worked);
        var ended = answers.stillExpired(workspaceId, cutoff, sent.activeItems(workspaceId, cutoff), worked);
        if (ended.isEmpty()) return 0;
        answers.deleteHistory(workspaceId, ended);
        return worked.size();
    }
}
