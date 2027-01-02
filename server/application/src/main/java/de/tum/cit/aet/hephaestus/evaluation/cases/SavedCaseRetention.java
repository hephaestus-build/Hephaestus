package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.evaluation.cases.SavedCaseRepository.Owner;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseRetention;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestTransactions;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.stereotype.Component;

/** Access ends at read time. This sweep also removes cases whose owners never come back. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@Slf4j
public class SavedCaseRetention implements CaseRetention {
    private final PersonDataCopyFence fence;
    private final WorkspaceLocks workspaces;
    private final CleanupRuns.Cleanup cleanup;
    private final OwnerScope owners;
    private final CaseRows cases;
    private final CaseAccess access;
    private final ReviewRequestTransactions transactions;

    SavedCaseRetention(
            PersonDataCopyFence fence,
            WorkspaceLocks workspaces,
            CleanupRuns runs,
            OwnerScope owners,
            CaseRows cases,
            CaseAccess access,
            ReviewRequestTransactions transactions) {
        this.fence = fence;
        this.workspaces = workspaces;
        this.cleanup = runs.cleanup("saved_case_retention");
        this.owners = owners;
        this.cases = cases;
        this.access = access;
        this.transactions = transactions;
    }

    /** The review batch driver calls this in each of its passes. The floor of the lock spaces the runs. */
    @Override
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
                            if (OrganizationJobs.workspace(owner.workspaceId())
                                    .call(() -> transactions.write(() -> expire(owner, id)))) deleted++;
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
        long ws = owner.workspaceId();
        // A start must take the same lock before it creates a Run. Read the last activity under that lock.
        if (workspaces.tryHold(ws) == WorkspaceLocks.Hold.BUSY || !transactions.tryShareContext(ws)) return false;
        var savedCase = cases.findCase(ws, owner.accountId(), id).orElse(null);
        if (savedCase == null) return false;
        var state = access.check(savedCase, false);
        if (state == CaseAccess.Access.AVAILABLE || state == CaseAccess.Access.PAUSED) return false;
        return cases.delete(ws, owner.accountId(), id);
    }

    private static void report(Owner owner, RuntimeException failure) {
        log.warn(
                "case.retention: saved case maintenance failed in workspace {} ({})",
                owner.workspaceId(),
                failure.getClass().getName());
    }
}
