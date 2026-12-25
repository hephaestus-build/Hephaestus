package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person who joins a workspace by their own act through a team project join link, and who may do so. */
@Service
@RequiredArgsConstructor
public class MembershipByLink {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final WorkspaceSourceConnection sourceConnection;
    private final MembershipAudit audit;

    /**
     * Whether provider roster sync decides who is a member: an organization or group account with a source-control
     * connection that is not disconnected. Each source-control adapter syncs the organization's or group's members, and
     * sync departs every member whom the roster lacks, whatever the role source.
     */
    @Transactional(readOnly = true)
    public boolean membersFollowProviderRoster(long workspaceId) {
        return workspaces
                        .findById(workspaceId)
                        .filter(workspace -> workspace.getAccountType() == AccountType.ORG)
                        .isPresent()
                && sourceConnection.syncsMembers(workspaceId);
    }

    /**
     * The account, which has no current membership, joins the workspace by its own act through a team project join
     * link: a new membership, or an ended one that comes back, as {@code MEMBER} with a role that a person decided. It
     * is recorded as a created role. The membership is share-locked until the caller's transaction ends.
     *
     * <p>The caller holds the workspace share-locked, which every other membership change locks for update, so no
     * removal, leave or sync runs beside it. Two joins of the same account make one membership. A former admin who
     * comes back as {@code MEMBER} narrows a role, so the database raises the workspace's authority generation: that
     * write waits for the other share holders of the workspace row, and two such joins at once can end in a deadlock
     * that the database breaks.
     *
     * @return whether this call made the membership; false when a join beside it made it first
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean join(long workspaceId, long accountId) {
        var place = memberships
                .findPlaceFacts(workspaceId, accountId)
                .map(MembershipRepository.PlaceFacts::place)
                .orElse(null);
        // The caller holds the workspace share-locked, so another join of the account can commit after this read. Each
        // write names in SQL what it expects, and the join that comes second writes nothing.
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
