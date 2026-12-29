package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseRepository.Owner;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.stereotype.Component;

/** Access ends at read time. This sweep also removes cases whose owners never come back. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@Slf4j
public class CaseRetention {
    private final PersonDataCopyFence fence;
    private final WorkspaceLocks workspaces;
    private final CleanupRuns.Cleanup cleanup;
    private final OwnerScope owners;
    private final CaseRows cases;
    private final CaseAccess access;
    private final Clock clock;
    private final PracticeTrialProperties trials;
    private final ReviewRequestTransactions transactions;

    CaseRetention(
            PersonDataCopyFence fence,
            WorkspaceLocks workspaces,
            CleanupRuns runs,
            OwnerScope owners,
            CaseRows cases,
            CaseAccess access,
            Clock clock,
            PracticeTrialProperties trials,
            ReviewRequestTransactions transactions) {
        this.fence = fence;
        this.workspaces = workspaces;
        this.cleanup = runs.cleanup("saved_case_retention");
        this.owners = owners;
        this.cases = cases;
        this.access = access;
        this.clock = clock;
        this.trials = trials;
        this.transactions = transactions;
    }

    /** The review batch driver calls this in each of its passes. The floor of the lock spaces the runs. */
    @SchedulerLock(name = "calibration-retention", lockAtMostFor = "PT5M", lockAtLeastFor = "PT3M30S")
    public void purge() {
        long deleted = 0;
        try {
            boolean complete = true;
            for (var owner : cases.owners()) {
                try {
                    var ids = transactions.read(() -> {
                        owners.ofJob(owner.accountId());
                        return cases.captureIds(owner.workspaceId(), owner.accountId());
                    });
                    for (var id : ids) {
                        try {
                            if (transactions.write(() -> expire(owner, id))) deleted++;
                        } catch (RuntimeException failure) {
                            report(owner, failure);
                            complete = false;
                        }
                    }
                } catch (RuntimeException failure) {
                    report(owner, failure);
                    complete = false;
                }
            }
            cleanup.ended(deleted, complete);
        } catch (RuntimeException failure) {
            cleanup.failed(deleted);
            throw failure;
        }
    }

    private boolean expire(Owner owner, UUID id) {
        if (!fence.tryHoldForCapture()) return false;
        owners.ofJob(owner.accountId());
        var now = clock.instant();
        long ws = owner.workspaceId();
        if (!cases.expired(ws, owner.accountId(), id, now, now.minus(trials.retention()))) {
            var capture = cases.findCapture(ws, owner.accountId(), id).orElse(null);
            if (capture == null) return false;
            var state = access.check(capture, false);
            if (state == CaseAccess.Access.AVAILABLE || state == CaseAccess.Access.PAUSED) return false;
        }
        // A start takes this lock before it creates a trial that the deletion must detach.
        return workspaces.tryHold(ws) != WorkspaceLocks.Hold.BUSY
                && transactions.tryShareContext(ws)
                && cases.delete(ws, owner.accountId(), id);
    }

    private static void report(Owner owner, RuntimeException failure) {
        log.warn(
                "case.retention: saved case maintenance failed in workspace {} ({})",
                owner.workspaceId(),
                failure.getClass().getName());
    }
}
