package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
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
    private final Clock clock;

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
        if (memberships
                .holdEmergencyAccess(workspaceId, CurrentAccount.requireId())
                .filter(id -> WorkspaceElevationContext.grant(workspaceId)
                        .filter(id::equals)
                        .isPresent())
                .isEmpty()) {
            throw new EntityNotFoundException("Workspace", workspaceId);
        }
        var owners = new MembershipRequest.Owners(memberships.findOwnerAccountIds(workspaceId));
        // An account erasure deletes membership rows without the workspace lock, so the row lock keeps it from
        // removing this one between the check and the update. A row it already deleted is not found.
        // An owner refuses the appointment of anybody, and that refusal must not wait for the row.
        var member = owners.active().isEmpty()
                ? memberships.lockMembership(workspaceId, accountId).orElse(null)
                : null;
        var wish = new MembershipRequest.AppointOwner(
                owners, member != null && memberships.isActiveMember(workspaceId, accountId));
        var place = member == null ? null : member.place();
        var change = switch (new MembershipRequest(accountId, place, wish).answer()) {
            case MembershipRequest.Change made -> made;
            case MembershipRequest.Refused(var reason) ->
                throw MembershipDecisions.refusal(reason, workspace, accountId);
            case MembershipRequest.Stays _ -> throw new IllegalStateException("An owner is appointed or refused");
        };
        if (member == null) throw new IllegalStateException("Only a member is appointed");
        var before = MembershipService.snapshot(member);
        var previousRole = member.getRole();
        member.become(change.after(), clock.instant());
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
