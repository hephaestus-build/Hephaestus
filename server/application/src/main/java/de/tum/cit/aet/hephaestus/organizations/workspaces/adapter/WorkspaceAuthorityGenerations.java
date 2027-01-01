package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.AuthorityGenerations;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The workspace's authorization generation. The database raises it on every narrowing of a membership, whichever
 * writer removed or demoted the member ({@code membership_narrows_authority}), and when the workspace leaves active
 * ({@code workspace_status_narrows_authority}).
 */
@Component
@RequiredArgsConstructor
class WorkspaceAuthorityGenerations implements AuthorityGenerations {

    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;

    /** In the caller's transaction when there is one, so a stamp and the check it covers read in one order. */
    @Override
    @Transactional(readOnly = true)
    public OptionalLong workspace(long workspaceId) {
        return workspaces
                .findAuthorityGeneration(workspaceId)
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }

    /**
     * Two statements, the lock first. A narrowing that committed while the lock statement ran is not in that
     * statement's snapshot of the membership, but it is in the next statement's.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<Long> holdMember(long workspaceId, long accountId) {
        Hold<Long> generation = Hold.skipped(
                workspaces.lockActiveAuthorityGeneration(workspaceId), () -> workspaces.isActive(workspaceId));
        if (!(generation instanceof Hold.Held<Long>)) return generation;
        return memberships.isCurrentMember(workspaceId, accountId) ? generation : Hold.missing();
    }
}
