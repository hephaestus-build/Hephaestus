package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** The locks of each write to an admin's saved cases and comparisons, in their order. */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class CaseHold {
    private final PersonDataCopyFence fence;
    private final OwnerScope owners;
    private final WorkspaceQueries workspaces;
    private final Removals removals;
    private final StandingWorkspaceAccess admins;
    private final ReviewRequestTransactions transactions;

    /** Returns the account of the act, which owns the transaction from here on. */
    public long hold(PersonAct act, long ws) {
        fence.holdForCapture();
        long owner = owners.fromPrincipal(act);
        holdWorkspace(ws, owner);
        return owner;
    }

    void trial(long ws, long owner) {
        fence.holdForCapture();
        owners.ofWorkspaceJob(ws);
        holdWorkspace(ws, owner);
    }

    void holdWorkspace(long ws, long owner) {
        if (workspaces.findByIdForUpdate(ws).isEmpty()
                || !removals.holdForAccount(owner, Removals.AccountWrite.RECORD)
                || !admins.mayAdminister(ws, owner)) throw unknown();
        if (!transactions.tryShareContext(ws))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ERASURE_RUNNING,
                    "The workspace is being updated. Try again in a minute.");
    }

    public static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not find that saved case.");
    }
}
