package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountStatusLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceAdministratorLocks;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AccountMembershipQueryAdapter implements AccountMembershipQuery, WorkspaceAdministratorLocks {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final AccountStatusLocks accountLocks;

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
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<List<Long>> holdAdministratorAccountIds(long workspaceId) {
        // Account purge takes the account lock before it removes memberships.
        var active = accountLocks.holdActiveAccounts(memberships.findAdministratorAccountIds(workspaceId));
        var held = active.isEmpty() ? List.<Long>of() : memberships.lockAdministratorAccountIds(workspaceId, active);
        return held.equals(memberships.findAdministratorAccountIds(workspaceId)) ? Optional.of(held) : Optional.empty();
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
    public boolean isActiveMember(long workspaceId, long accountId) {
        return memberships.isActiveMember(workspaceId, accountId);
    }
}
