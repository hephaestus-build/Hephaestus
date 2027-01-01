package de.tum.cit.aet.hephaestus.ai.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** The ledger comes last in the lock order, as in a reservation and in an erasure. */
@Component
@Order(50)
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionCallAbsorptionContributor implements AccountAbsorptionContributor {
    private final LlmUsageEventRepository ledger;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        ledger.absorbSessionAccount(claimedAccountId, unclaimedAccountId);
    }
}
