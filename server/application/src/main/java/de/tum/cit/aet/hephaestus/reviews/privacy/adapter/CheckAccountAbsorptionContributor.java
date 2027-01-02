package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CaseAbsorption;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(20)
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class CheckAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final PracticesPrivacyRepository rows;
    private final CaseAbsorption cases;
    private final ActorPlaces places;

    @Override
    @Transactional
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        rows.reassignMembers(claimedAccountId, unclaimedAccountId);
        // Never transfer a private expectation to another account, even after a restore.
        cases.eraseOwnedCases(unclaimedAccountId);
        rows.flush();
        places.inOwnWorkspaces(workspace -> {
            rows.lockAccountChecks(workspace, claimedAccountId, unclaimedAccountId);
            rows.reassignChecks(workspace, claimedAccountId, unclaimedAccountId);
            rows.reassignProblems(workspace, claimedAccountId, unclaimedAccountId);
            rows.reassignQuotes(workspace, claimedAccountId, unclaimedAccountId);
        });
    }

    @Override
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        if (cases.hasOwnedCases(unclaimedAccountId))
            throw new IllegalStateException("The unclaimed account still owns saved cases.");
        rows.flush();
        places.inOwnWorkspaces(workspace -> {
            if (rows.hasAccountChecks(workspace, unclaimedAccountId))
                throw new IllegalStateException("Product attribution was not fully absorbed.");
        });
    }
}
