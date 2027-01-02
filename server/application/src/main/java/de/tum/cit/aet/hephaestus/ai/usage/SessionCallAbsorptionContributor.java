package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** The ledger comes last in the lock order, as in a reservation and in an erasure. */
@Component
@Order(50)
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class SessionCallAbsorptionContributor implements AccountAbsorptionContributor {
    private final LlmUsageEventRepository ledger;
    private final ActorPlaces places;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        ledger.flush();
        places.inOwnWorkspaces(
                workspace -> ledger.absorbSessionAccount(workspace, claimedAccountId, unclaimedAccountId));
    }
}
