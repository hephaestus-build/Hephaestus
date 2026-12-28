package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(20)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final PracticesPrivacyRepository rows;
    private final Clock clock;
    private final EvidenceFolderPersonDataCatalog copies;

    @Override
    @Transactional
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        rows.lockAccountReviews(claimedAccountId, unclaimedAccountId);
        // Never transfer a private expectation to another account, even after a restore.
        copies.eraseOwnedCases(unclaimedAccountId);
        rows.lockAccountResults(claimedAccountId, unclaimedAccountId);
        rows.endOverlappingClaims(claimedAccountId, unclaimedAccountId, clock.instant());
        rows.reassignResults(claimedAccountId, unclaimedAccountId);
        rows.reassignMembers(claimedAccountId, unclaimedAccountId);
    }

    @Override
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        if (copies.hasOwnedCases(unclaimedAccountId))
            throw new IllegalStateException("The unclaimed account still owns saved cases.");
        if (rows.hasAccountResults(unclaimedAccountId))
            throw new IllegalStateException("Product attribution was not fully absorbed.");
    }
}
