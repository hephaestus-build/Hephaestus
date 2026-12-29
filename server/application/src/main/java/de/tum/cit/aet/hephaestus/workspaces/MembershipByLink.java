package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person who joins a workspace by their own act through a workspace join link, and who may do so. */
@Service
@RequiredArgsConstructor
public class MembershipByLink {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final ConnectedProvider provider;
    private final MembershipAudit audit;

    /**
     * Whether provider roster sync decides who is a member: an organization or group account with a source-control
     * connection that is active. Each source-control adapter syncs the organization's or group's members, and
     * sync departs every member whom the roster lacks, whatever the role source.
     */
    @Transactional(readOnly = true)
    public boolean membersFollowProviderRoster(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> membersFollowProviderRoster(workspace, false))
                .isPresent();
    }

    boolean membersFollowProviderRoster(Workspace workspace, boolean hasActiveSource) {
        return workspace.getAccountType() == AccountType.ORG
                && (hasActiveSource || provider.syncsMembers(workspace.getId()));
    }

    /** The caller holds the workspace for update. Existing members keep their roles. */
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
