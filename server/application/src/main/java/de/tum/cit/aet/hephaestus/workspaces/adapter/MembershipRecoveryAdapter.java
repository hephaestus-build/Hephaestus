package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceJoinLinkRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends a restored membership again without a role-change event, an audit row or a journal fact: the replay record holds
 * the original fact, and the people whom the end affected were told when it happened.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MembershipRecoveryAdapter implements RestoredMemberships {
    private final MembershipRepository memberships;
    private final WorkspaceJoinLinkRepository links;

    @Override
    public void forgetJoinLinks() {
        links.deleteAllLinks();
    }

    @Override
    @Transactional
    public boolean endAgain(long workspaceId, long accountId, EndedBy endedBy, Instant at) {
        // An administrator's removal leaves the provider source, as removeMembership does; an owner keeps PERSON.
        Membership.RoleSource source =
                endedBy == EndedBy.PERSON ? Membership.RoleSource.PERSON : Membership.RoleSource.PROVIDER;
        return memberships.endAgain(workspaceId, accountId, source.name(), at) > 0;
    }
}
