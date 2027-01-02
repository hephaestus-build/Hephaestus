package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipRosterService implements MembershipRoster {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final People accounts;
    private final PeopleRegistry people;
    private final Clock clock;
    private final ConnectionPeople connections;

    @Override
    @Transactional
    public Map<PersonIdentity, Long> admitMembers(long workspaceId, Map<PersonIdentity, String> humans) {
        if (humans.isEmpty()) return Map.of();
        people.holdBeforeEnsuring(humans.keySet());
        var workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        if (workspace.getStatus() != Workspace.WorkspaceStatus.ACTIVE) return Map.of();
        // The list of the connection that sets roles decides alone who stays, as before the person wrote here.
        boolean holds = !connections.choice(workspaceId).followsRoles();
        var members = new LinkedHashMap<PersonIdentity, Long>();
        humans.forEach((identity, name) -> people.ensureHuman(identity, name)
                .account()
                .filter(accountId -> member(workspaceId, accountId, holds))
                .ifPresent(accountId -> members.put(identity, accountId)));
        return members;
    }

    /** Whether the account is a current member after it joins: a departed member stays departed. */
    private boolean member(long workspaceId, long accountId, boolean holds) {
        var account = accounts.find(accountId).orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        var existing = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .orElse(null);
        var wish = new MembershipRequest.AdmitFromRoster(account.status());
        var place = existing == null ? null : existing.place();
        if (new MembershipRequest(accountId, place, wish).answer()
                instanceof MembershipRequest.Change(var after, var _)) {
            if (existing != null) {
                existing.become(after, clock.instant());
                existing.setJoinedDirectly(holds);
            } else {
                // It replaces no row that a concurrent insertion wrote after the read.
                memberships.insertIfAbsent(workspaceId, accountId, after.role().name(), false, holds);
            }
        }
        return memberships.isCurrentMember(workspaceId, accountId);
    }
}
