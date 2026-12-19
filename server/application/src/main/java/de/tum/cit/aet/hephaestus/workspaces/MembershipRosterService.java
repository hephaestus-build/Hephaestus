package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipRosterService implements MembershipRoster, MembershipPageQuery {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final AccountDirectory accounts;
    private final PeopleRegistry people;

    @Override
    @Transactional(readOnly = true)
    public List<Long> accountIdsToRedact(long workspaceId) {
        return memberships.findAccountIdsToRedact(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrentMember(long workspaceId, long accountId) {
        return memberships.existsByWorkspace_IdAndId_AccountIdAndLeftAtIsNull(workspaceId, accountId);
    }

    @Override
    @Transactional
    public Map<PersonIdentity, Long> admitMembers(long workspaceId, Map<PersonIdentity, String> humans) {
        if (humans.isEmpty()) return Map.of();
        people.holdBeforeEnsuring(humans.keySet());
        var workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        if (workspace.getStatus() != Workspace.WorkspaceStatus.ACTIVE) return Map.of();
        var members = new LinkedHashMap<PersonIdentity, Long>();
        humans.forEach((identity, name) -> people.ensureHuman(identity, name)
                .account()
                .filter(accountId -> member(workspaceId, accountId))
                .ifPresent(accountId -> members.put(identity, accountId)));
        return members;
    }

    /** Whether the account is a current member after it joins: a departed member stays departed. */
    private boolean member(long workspaceId, long accountId) {
        var existing = memberships.findByWorkspace_IdAndId_AccountId(workspaceId, accountId);
        if (existing.isPresent()) return existing.get().getLeftAt() == null;
        var account = accounts.find(accountId).orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        if (account.status() != Account.Status.UNCLAIMED && account.status() != Account.Status.ACTIVE) return false;
        memberships.insertIfAbsent(workspaceId, accountId, Membership.WorkspaceRole.MEMBER.name(), false);
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .map(member -> member.getLeftAt() == null)
                .orElse(false);
    }
}
