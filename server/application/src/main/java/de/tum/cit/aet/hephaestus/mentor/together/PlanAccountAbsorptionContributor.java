package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Gives the feedback plans of an unclaimed account to the person who claims it. Nobody signed in to that account, so it
 * has no Mentor, and its entries are all for the work.
 */
@Component
@Order(27) // After the results (20) and the feedback (25): a review plans feedback after it stored its results.
@RequiredArgsConstructor
class PlanAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final ClaimedPersonRepository plans;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        String before = People.toolAccount(unclaimedAccountId);
        String person = People.person(claimedAccountId);
        if (plans.lockItems(before).isEmpty()) {
            return;
        }
        plans.renameInSends(before, person);
        plans.renameInNews(before, person);
        plans.dropDoubleEntries(before, person);
        plans.giveEntries(before, person, claimedAccountId);
    }
}
