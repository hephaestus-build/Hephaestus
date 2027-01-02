package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person who joins a workspace by their own act through a workspace join link, and who may do so. */
@Service
@RequiredArgsConstructor
public class MembershipByLink {
    private final MembershipRepository memberships;
    private final MembershipAudit audit;

    /** The caller holds the workspace for update. Existing members keep their roles and gain a second hold. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean join(long workspaceId, long accountId) {
        var place = memberships
                .findPlaceFacts(workspaceId, accountId)
                .map(MembershipRepository.PlaceFacts::place)
                .orElse(null);
        boolean joined = new MembershipRequest(accountId, place, new MembershipRequest.JoinByLink()).answer()
                        instanceof MembershipRequest.Change(var after, var _)
                && (memberships.insertJoinedByLink(
                                        workspaceId,
                                        accountId,
                                        after.role().name(),
                                        after.source().name())
                                == 1
                        || memberships.rejoinByLink(
                                        workspaceId,
                                        accountId,
                                        after.role().name(),
                                        after.source().name())
                                == 1);
        if (!joined) memberships.holdByLink(workspaceId, accountId);
        if (memberships.lockStandingMembership(workspaceId, accountId).isEmpty()) {
            throw new IllegalStateException("A membership made under the workspace lock is not current");
        }
        if (joined) {
            var member = memberships
                    .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                    .orElseThrow(() -> new EntityNotFoundException("Membership", accountId));
            audit.roleChanged(
                    ConfigAuditEntry.created(
                            ConfigAuditEntityType.WORKSPACE_ROLE,
                            accountId,
                            workspaceId,
                            MembershipService.snapshot(member)),
                    member,
                    null,
                    accountId);
        }
        return joined;
    }
}
