package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceHasOwnerException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The way back to an owner. An erasure or an account deletion never waits for ownership, so it can remove the last
 * owner; an instance admin then makes a current member the owner. A workspace with an owner whose account is active
 * refuses: its owners decide.
 */
@Service
@RequiredArgsConstructor
public class OwnerAppointmentService {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final MembershipAudit audit;

    /**
     * Makes the member the owner. The account must be active, so the new owner can sign in. A workspace that
     * admits no appointment under the lock answers as unknown, as the workspace filter does.
     */
    @Transactional
    public void appoint(long workspaceId, long accountId) {
        var workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .filter(WorkspaceAdmission::admitsOwnerAppointment)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        if (!memberships.findOwnerAccountIds(workspaceId).isEmpty())
            throw new WorkspaceHasOwnerException(workspace.getDisplayName());
        // An account erasure deletes membership rows without the workspace lock, so the row lock keeps it from
        // removing this one between the check and the update. A row it already deleted is not found.
        var member = memberships.lockMembership(workspaceId, accountId).orElse(null);
        if (member == null || !memberships.isActiveMember(workspaceId, accountId))
            throw new InvalidInputException("Only a current member with an active account can become the owner.");
        var before = MembershipService.snapshot(member);
        var previousRole = member.getRole();
        member.setRole(Membership.WorkspaceRole.OWNER);
        audit.roleChanged(
                ConfigAuditEntry.updated(
                        ConfigAuditEntityType.WORKSPACE_ROLE,
                        accountId,
                        workspaceId,
                        before,
                        MembershipService.snapshot(member)),
                member,
                previousRole,
                CurrentAccount.idOrNull());
        memberships.save(member);
    }
}
