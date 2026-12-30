package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Gives the feedback plans of an unclaimed account, and the notes that sessions hold about it, to the person who claims
 * it. Nobody signed in to that account, so it
 * has no Mentor, and its entries are all for the work.
 */
@Component
@Order(27) // After the results (20) and the feedback (25): a review plans feedback after it stored its results.
@RequiredArgsConstructor
class PlanAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final ClaimedPersonRepository plans;
    private final SessionPersonRepository appearances;
    private final ApplicationEventPublisher events;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        give(People.toolAccount(unclaimedAccountId), claimedAccountId);
    }

    @Override
    public void claimedInPlace(long accountId) {
        give(People.toolAccount(accountId), accountId);
    }

    private void give(String before, long accountId) {
        String person = People.person(accountId);
        for (var one : plans.takeAppearances(before)) {
            appearances.add(one.workspaceId(), one.session(), new String[] {person});
            events.publishEvent(SessionSubject.claimed(one.workspaceId(), one.session(), before, person));
        }
        if (plans.lockItems(before).isEmpty()) {
            return;
        }
        plans.renameInSends(before, person);
        plans.renameInNews(before, person);
        plans.dropDoubleEntries(before, person);
        plans.giveEntries(before, person, accountId);
    }
}
