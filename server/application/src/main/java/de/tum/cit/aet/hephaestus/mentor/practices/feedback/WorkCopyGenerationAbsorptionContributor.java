package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkCopyGenerationAbsorptionContributor implements AccountAbsorptionContributor {
    private final WorkCopyGenerationRepository generations;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        generations.absorbAccount(claimedAccountId, unclaimedAccountId);
    }
}
