package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The workspace's authorization generation. The database raises it on every narrowing of a membership, whichever
 * writer removed or demoted the member, and writes the new number on that membership
 * ({@code membership_narrows_authority}). It also raises it when the workspace leaves active, and keeps that number as
 * the workspace's closed generation ({@code workspace_status_narrows_authority}).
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
     * A person without a membership row is refused: theirs was deleted after the request, or they asked without one, as
     * an instance admin can. A stamp above the current generation is refused too, because no request could have read it.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean holds(AuthorizationStamp stamp, long workspaceId, Supplier<Optional<Set<Long>>> people) {
        Long requested = stamp.workspace();
        OptionalLong current = workspace(workspaceId);
        if (requested == null || current.isEmpty() || current.getAsLong() < requested) return false;
        if (current.getAsLong() == requested) return true;
        if (!workspaces.isOpenSinceGeneration(workspaceId, requested)) return false;
        return people.get()
                .filter(served -> served.isEmpty()
                        || memberships.countUnnarrowedSince(workspaceId, requested, served) == served.size())
                .isPresent();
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
