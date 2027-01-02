package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceJoinLinkRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MembershipEndedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ends a restored membership again without a role-change event, an audit row or a journal fact: the replay record holds
 * the original fact, and the people whom the end affected were told when it happened.
 */
@OwnerScope.StoredOwnerOperation
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MembershipRecoveryAdapter implements RestoredMemberships {
    private final MembershipRepository memberships;
    private final WorkspaceJoinLinkRepository links;
    private final WorkspaceRepository workspaces;
    private final OwnerScope owners;
    private final PlatformTransactionManager transactions;
    private final ApplicationEventPublisher events;

    @Override
    public void forgetJoinLinks() {
        var transaction = new TransactionTemplate(transactions);
        for (long workspaceId : workspaces.findIds()) {
            transaction.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(workspaceId);
                links.revoke(workspaceId);
            });
        }
    }

    @Override
    @Transactional
    public boolean endAgain(long workspaceId, long accountId, EndedBy endedBy, Instant at) {
        // An administrator's removal leaves the provider source, as removeMembership does; an owner keeps PERSON.
        Membership.RoleSource source =
                endedBy == EndedBy.PERSON ? Membership.RoleSource.PERSON : Membership.RoleSource.PROVIDER;
        if (memberships.endAgain(workspaceId, accountId, source.name(), at) == 0) return false;
        events.publishEvent(new MembershipEndedEvent(workspaceId, accountId));
        return true;
    }
}
