package de.tum.cit.aet.hephaestus.delivery;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Keeps the outbox actions of an unclaimed account when a person claims it. The deletion of that account would delete
 * them, and with them the only proof that a started write may have reached its provider (ADR 0151 decision 2).
 *
 * <p>An action keeps its lane and its keys, which the markers at the provider carry. Only its subject moves.
 *
 * <p>After the owners that queue actions (25), so the claim locks an owner before its actions. A send that ends or
 * settles locks its action first and then its owner. The two meet only on one owner, and the database ends a rare
 * cycle between them by aborting one transaction. Nothing is half moved. If the claim aborts, that sign-in fails and
 * the claim runs again at the next sign-in.
 */
@Component
@Order(28)
@RequiredArgsConstructor
class ActionAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final AgentActions actions;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        actions.absorbAccount(claimedAccountId, unclaimedAccountId);
    }
}
