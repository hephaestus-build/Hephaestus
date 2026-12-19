package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(10)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipAbsorptionContributor implements AccountAbsorptionContributor {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;

    /**
     * The workspaces of the unclaimed account's memberships, locked as a membership change locks them, before any row
     * of them moves: deleting a membership cascades to its team memberships and then updates the workspace. A team seal
     * holds the workspace before the team's members, so the two meet only at the workspace. Every write of the claim is
     * in one of these workspaces. They come before the two account rows, as in a member sync, which holds a workspace
     * and then waits for the accounts that it lists. The claimed account's other workspaces stay unlocked: the claim
     * writes nothing in them.
     */
    @Override
    public void beforeAbsorb(long claimedAccountId, long unclaimedAccountId) {
        workspaces.lockForMembershipChangeOf(List.of(unclaimedAccountId));
    }

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        memberships.lockByAccountIds(List.of(claimedAccountId, unclaimedAccountId));
        memberships.absorbAccount(claimedAccountId, unclaimedAccountId);
    }

    @Override
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        memberships.deleteByAccountId(unclaimedAccountId);
    }
}
