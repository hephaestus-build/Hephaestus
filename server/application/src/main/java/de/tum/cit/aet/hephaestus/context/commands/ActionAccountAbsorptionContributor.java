package de.tum.cit.aet.hephaestus.context.commands;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Keeps the outbox actions of an unclaimed account when a person claims it. The deletion of that account would delete
 * them, and with them the only proof that a started write may have reached its provider (ADR 0151 decision 2).
 *
 * <p>An action keeps its lane and its keys, which the markers at the provider carry. Only its subject moves.
 *
 * <p>After the feedback (25) and the conversations (30), so the claim locks an owner before its actions, as a send
 * does.
 */
@Component
@Order(35)
@RequiredArgsConstructor
class ActionAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final AgentActions actions;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        actions.absorbAccount(claimedAccountId, unclaimedAccountId);
    }
}
