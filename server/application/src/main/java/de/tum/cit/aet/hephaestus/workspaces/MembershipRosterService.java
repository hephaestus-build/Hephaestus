package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipRosterService implements MembershipRoster, MembershipPageQuery {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final People accounts;
    private final PeopleRegistry people;
    private final Clock clock;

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
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public List<Long> accountIdsEverJoined(long workspaceId) {
        return memberships.findAccountIdsEverJoined(workspaceId);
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
        var account = accounts.find(accountId).orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        var existing = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .orElse(null);
        var wish = new MembershipRequest.AdmitFromRoster(account.status());
        var place = existing == null ? null : existing.place();
        if (new MembershipRequest(accountId, place, wish).answer()
                instanceof MembershipRequest.Change(var after, var _)) {
            if (existing != null) existing.become(after, clock.instant());
            // It replaces no row that a concurrent insertion wrote after the read.
            else memberships.insertIfAbsent(workspaceId, accountId, after.role().name(), false);
        }
        return memberships.isCurrentMember(workspaceId, accountId);
    }
}
