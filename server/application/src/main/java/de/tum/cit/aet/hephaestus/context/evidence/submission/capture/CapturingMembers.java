package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException.Reason.WORKSPACE_UNAVAILABLE;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.context.access.spi.WorkReaders;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Admits a person to the boards of a workspace: an active account that is a current member of an active workspace. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CapturingMembers implements WorkReaders {
    private final WorkspaceQueries workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceMemberships members;
    private final People accounts;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final OwnerScope owners;

    /** Checks the member and binds the owner, for a read of what the member sent. */
    @Override
    public long require(PersonAct act, long workspaceId) {
        return requireSender(act, workspaceId).id();
    }

    public People.AccountView requireSender(PersonAct act, long workspaceId) {
        var sender = requireMember(act, workspaceId);
        owners.fromPrincipal(act);
        return sender;
    }

    /**
     * Only checks the member. A read of what everybody on a board sees goes on in the same transaction, and the rows of
     * a workspace stay closed to a transaction that binds an account.
     */
    People.AccountView requireMember(PersonAct act, long workspaceId) {
        long accountId = act.requireSelf();
        if (workspaces
                .findById(workspaceId)
                .filter(WorkspaceQueries.ReviewWorkspace::active)
                .isEmpty()) throw new CaptureRefusedException(WORKSPACE_UNAVAILABLE);
        var account = accounts.find(accountId)
                .filter(People.AccountView::active)
                .orElseThrow(() -> new CaptureRefusedException(WORKSPACE_UNAVAILABLE));
        if (members.activeRole(workspaceId, accountId).isEmpty())
            throw new CaptureRefusedException(WORKSPACE_UNAVAILABLE);
        return account;
    }

    /**
     * The same, held until the transaction ends. The copy fence comes first, so an erasure waits for what is stored.
     */
    long hold(PersonAct act, long workspaceId) {
        copies.holdForCapture();
        long accountId = owners.fromPrincipal(act);
        if (!workspaceLocks.holdActive(workspaceId)
                || !removals.holdForAccount(accountId, Removals.AccountWrite.RECORD_UPDATE)
                || !workspaceLocks.holdMember(workspaceId, accountId))
            throw new CaptureRefusedException(WORKSPACE_UNAVAILABLE);
        return accountId;
    }
}
