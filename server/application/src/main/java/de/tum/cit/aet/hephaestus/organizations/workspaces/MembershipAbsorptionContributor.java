package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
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
    private final ConnectionPeople connections;

    /**
     * The workspaces of the unclaimed account's memberships, locked as a membership change locks them, before any row
     * of them moves: deleting a membership updates the workspace. Every write of the claim is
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
        var locked = memberships.lockByAccountIds(List.of(claimedAccountId, unclaimedAccountId));
        memberships.absorbAccount(claimedAccountId, unclaimedAccountId);
        for (var member : locked) {
            if (Objects.equals(member.getAccountId(), unclaimedAccountId))
                connections.absorb(
                        Objects.requireNonNull(member.getId().getWorkspaceId()), claimedAccountId, unclaimedAccountId);
        }
    }

    @Override
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        memberships.deleteByAccountId(unclaimedAccountId);
    }
}
