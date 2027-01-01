package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Gives the feedback plans of an unclaimed account, and the notes that sessions hold about it, to the person who claims
 * it. Nobody signed in to that account, so it has no personal session, and its entries are all for the work.
 */
@Component
@Order(27) // After the results (20) and the feedback (25): a review plans feedback after it stored its results.
@RequiredArgsConstructor
class PlanAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final ClaimedPersonRepository plans;
    private final ApplicationEventPublisher events;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        give(unclaimedAccountId, claimedAccountId);
    }

    @Override
    public void claimedInPlace(long accountId) {
        give(accountId, accountId);
    }

    private void give(long unclaimedAccountId, long accountId) {
        String before = People.toolAccount(unclaimedAccountId);
        String person = People.person(accountId);
        for (var one : plans.claim(unclaimedAccountId, accountId)) {
            events.publishEvent(SessionSubject.claimed(one.workspaceId(), one.session(), before, person));
        }
    }
}
