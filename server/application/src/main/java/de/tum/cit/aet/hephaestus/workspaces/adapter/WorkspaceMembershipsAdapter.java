package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipByLink;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceJoinDate;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceMembershipsAdapter implements WorkspaceMemberships, WorkspaceJoinDate {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final MembershipService memberVisibility;
    private final MembershipByLink byLink;
    private final ConfigAuditPort audit;

    @Override
    public Optional<WorkspaceRole> activeRole(long workspaceId, long accountId) {
        return memberships.findStandingRole(workspaceId, accountId);
    }

    @Override
    public Optional<Instant> joinedAt(long workspaceId, long accountId) {
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .filter(row -> row.getLeftAt() == null)
                .map(Membership::getJoinedAt);
    }

    @Override
    public List<Long> currentAccountIds(long workspaceId) {
        return memberships.findCurrentAccountIds(workspaceId);
    }

    @Override
    public List<Long> workspaceIds(long accountId) {
        var ids = new TreeSet<Long>();
        memberships
                .findById_AccountId(accountId)
                .forEach(membership -> ids.add(membership.getWorkspace().getId()));
        workspaces.findPersonalSpaceId(accountId).ifPresent(ids::add);
        return List.copyOf(ids);
    }

    @Override
    public boolean hasMembership(long workspaceId, long accountId) {
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .filter(row -> !row.isNeverJoined())
                .isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long accountIdForUser(long scmUserId) {
        return memberVisibility.accountIdForUser(scmUserId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void setContributorHidden(long workspaceId, long accountId, boolean hidden) {
        var workspace = workspaces.findByIdForUpdate(workspaceId).orElseThrow();
        var member = memberships.findByWorkspace_IdAndId_AccountId(workspaceId, accountId);
        boolean before = member.map(Membership::isHidden).orElse(false);
        if (before == hidden) return;
        if (member.isPresent() && member.get().getLeftAt() == null) {
            memberVisibility.updateMemberVisibility(workspaceId, accountId, hidden);
            return;
        }
        var retainedMember = member.orElseGet(() -> Membership.ofContributor(workspace, accountId));
        retainedMember.setHidden(hidden);
        memberships.save(retainedMember);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_VISIBILITY,
                workspace.getId(),
                workspaceId,
                new ObjectionSnapshot(before),
                new ObjectionSnapshot(hidden)));
    }

    @Override
    public boolean membersFollowProviderRoster(long workspaceId) {
        return byLink.membersFollowProviderRoster(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean joinByLink(long workspaceId, long accountId) {
        return byLink.join(workspaceId, accountId);
    }

    record ObjectionSnapshot(boolean contributorHidden) implements ConfigAuditSnapshot {}
}
