package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AccountMembershipQueryAdapter implements AccountMembershipQuery, AccountMembershipWorkspaces {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;

    @Override
    public List<Long> membershipWorkspaceIds(long accountId) {
        return memberships.findById_AccountId(accountId).stream()
                .map(member -> Objects.requireNonNull(member.getId().getWorkspaceId()))
                .distinct()
                .toList();
    }

    @Override
    public List<MembershipView> membershipsForAccount(long accountId) {
        return memberships.findById_AccountId(accountId).stream()
                .filter(member -> member.getLeftAt() == null)
                .map(member -> new MembershipView(
                        member.getWorkspace().getId(),
                        member.getWorkspace().getWorkspaceSlug(),
                        member.getWorkspace().getDisplayName(),
                        switch (member.getRole()) {
                            case OWNER -> Role.OWNER;
                            case ADMIN -> Role.ADMIN;
                            case MEMBER -> Role.MEMBER;
                        }))
                .toList();
    }

    @Override
    public List<Long> administratorAccountIds(long workspaceId) {
        return memberships.findAdministratorAccountIds(workspaceId);
    }

    @Override
    public List<Long> ownerAccountIds(long workspaceId) {
        return memberships.findOwnerAccountIds(workspaceId);
    }

    @Override
    public Optional<WorkspaceView> workspace(long workspaceId) {
        return workspaces.findNotificationViewById(workspaceId);
    }

    @Override
    public boolean isActiveVisibleMember(long workspaceId, long accountId) {
        return memberships.isActiveVisibleMember(workspaceId, accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdActiveVisibleMember(long workspaceId, long accountId) {
        return !memberships.lockActiveVisibleMembership(workspaceId, accountId).isEmpty();
    }

    @Override
    public boolean isAdministrator(long workspaceId, long accountId) {
        return memberships.isAdministrator(workspaceId, accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdWorkspaceAdmin(long workspaceId, long accountId) {
        return memberships.lockWorkspaceAdminAccount(workspaceId, accountId).isPresent();
    }

    @Override
    public boolean isActiveMember(long workspaceId, long accountId) {
        return memberships.isActiveMember(workspaceId, accountId);
    }
}
